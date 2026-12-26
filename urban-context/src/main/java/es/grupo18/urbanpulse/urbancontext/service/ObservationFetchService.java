package es.grupo18.urbanpulse.urbancontext.service;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.urbancontext.aemet.AemetClient;
import es.grupo18.urbanpulse.urbancontext.aemet.AemetObservation;
import es.grupo18.urbanpulse.urbancontext.aemet.AemetProperties;
import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Dataset;
import es.grupo18.urbanpulse.urbancontext.model.Observation;
import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;
import es.grupo18.urbanpulse.urbancontext.repository.ObservationRepository;

/**
 * Orquestación de lecturas de observaciones con **fetch on-demand** de AEMET.
 *
 * Estrategia:
 *   1. Si la caché (última Observation de la estación) tiene `createdAt`
 *      dentro de `aemet.cache-ttl`, se sirve desde BD sin tocar AEMET.
 *   2. Si está caducada o no existe, se hace una llamada a AEMET (con lock
 *      por `featureId` para evitar tormentas concurrentes), se persiste
 *      deduplicando por (featureId, timestamp) y se sirve desde BD.
 *   3. Si AEMET falla y hay caché (aunque esté caducada), se sirve la caché
 *      (DD-005 §7.4: conservar la última versión válida).
 *   4. Si AEMET falla y no hay caché, se propaga el error (503 salvo 404).
 *
 * Sin `featureId`: no se puede saber qué estación consultar, así que no se
 * dispara ningún fetch; se devuelven las observaciones ya almacenadas.
 */
@Service
public class ObservationFetchService {

    private static final Logger log = LoggerFactory.getLogger(ObservationFetchService.class);

    /** dataset_id sembrado por V2__observations_extended.sql. */
    public static final String AEMET_DATASET_ID = "aemet-observations";

    private final ObservationRepository observationRepository;
    private final DatasetRepository datasetRepository;
    private final ObservationService observationService;
    private final AemetClient aemetClient;
    private final AemetProperties aemetProperties;

    /** Lock por estación para serializar fetch+store del mismo idema. */
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public ObservationFetchService(ObservationRepository observationRepository,
                                   DatasetRepository datasetRepository,
                                   ObservationService observationService,
                                   AemetClient aemetClient,
                                   AemetProperties aemetProperties) {
        this.observationRepository = observationRepository;
        this.datasetRepository = datasetRepository;
        this.observationService = observationService;
        this.aemetClient = aemetClient;
        this.aemetProperties = aemetProperties;
    }

    /**
     * Listado con filtros y paginación. Si `featureId` viene informado,
     * garantiza datos frescos (fetch on-demand con caché) antes de consultar.
     */
    @Transactional
    public PageDTO<ObservationDTO> listObservations(String featureId,
                                                    Instant from,
                                                    Instant to,
                                                    Integer page,
                                                    int size) {
        if (featureId != null && !featureId.isEmpty()) {
            ensureCacheFresh(featureId);
        }
        return observationService.listObservations(featureId, from, to, page, size);
    }

    public ObservationDTO getObservationById(Integer id) {
        return observationService.getObservationById(id);
    }

    /**
     * Última observación de una estación. Siempre intenta tener caché fresca.
     */
    @Transactional
    public ObservationDTO getLatest(String featureId) {
        if (featureId == null || featureId.isEmpty()) {
            throw new ApiException(400, "featureId requerido");
        }
        ensureCacheFresh(featureId);
        return observationService.getLatestForFeature(featureId);
    }

    private void ensureCacheFresh(String featureId) {
        if (isCacheFresh(featureId)) return;

        ReentrantLock lock = locks.computeIfAbsent(featureId, k -> new ReentrantLock());
        lock.lock();
        try {
            // Doble check dentro del lock: si otra hebra ya lo refrescó, no repetimos.
            if (isCacheFresh(featureId)) return;

            try {
                List<AemetObservation> fetched = aemetClient.fetchStation(featureId);
                storeAll(fetched);
            } catch (ApiException ex) {
                if (ex.getStatus().value() == 404) {
                    // La estación no existe: error explícito al cliente.
                    throw ex;
                }
                // 5xx: registrar y dejar que el llamante lea lo que haya en BD.
                log.warn("AEMET no disponible para {} ({}), usando caché si existe",
                        featureId, ex.getMessage());
            } catch (Exception ex) {
                log.warn("AEMET no disponible para {} ({}), usando caché si existe",
                        featureId, ex.getMessage());
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * ¿La última Observation de esta estación se almacenó hace menos de `cacheTtl`?
     * Usa `created_at` (cuándo la guardamos nosotros), no `timestamp` (cuándo la
     * observó AEMET), porque AEMET publica con retraso: queremos limitar la
     * frecuencia de llamadas a la API, no la antigüedad del dato meteorológico.
     */
    private boolean isCacheFresh(String featureId) {
        var latest = observationRepository.findFirstByFeatureIdOrderByTimestampDesc(featureId);
        if (latest.isEmpty()) return false;
        Instant createdAt = latest.get().getCreatedAt();
        if (createdAt == null) return false;
        Instant threshold = Instant.now().minus(aemetProperties.cacheTtl());
        return createdAt.isAfter(threshold);
    }

    private void storeAll(List<AemetObservation> raw) {
        if (raw == null || raw.isEmpty()) return;

        Dataset dataset = datasetRepository.findByDatasetId(AEMET_DATASET_ID)
                .orElseThrow(() -> new IllegalStateException(
                        "Dataset AEMET no existe; aplica la migración V2 " +
                        "(dataset_id='" + AEMET_DATASET_ID + "')"));

        for (AemetObservation a : raw) {
            try {
                Observation obs = toObservation(a, dataset);
                if (obs == null) continue;
                if (observationRepository.existsByFeatureIdAndTimestamp(
                        obs.getFeatureId(), obs.getTimestamp())) {
                    continue;
                }
                observationRepository.save(obs);
            } catch (Exception ex) {
                log.warn("No se pudo almacenar observación AEMET: {}", ex.getMessage());
            }
        }
    }

    private Observation toObservation(AemetObservation a, Dataset dataset) {
        if (a.idema() == null || a.fint() == null) return null;
        Instant ts = parseAemetInstant(a.fint());
        if (ts == null) {
            log.warn("Timestamp AEMET inválido: '{}' para estación {}", a.fint(), a.idema());
            return null;
        }

        Observation obs = new Observation(a.idema(), ts);
        obs.setDatasetId(dataset.getId());
        obs.setTemperatureCelsius(a.ta());
        obs.setHumidityPercent(a.hr());
        if (a.vv() != null) obs.setWindSpeedKmh(a.vv() * 3.6);  // m/s → km/h
        obs.setWindDirectionDegrees(a.dv());
        obs.setPrecipitationMm(a.prec());
        obs.setPressureHpa(a.pres());
        return obs;
    }

    /**
     * AEMET entrega `fint` como `2026-12-26T10:00:00UTC` (con sufijo literal
     * "UTC"). Se normaliza a `Z` para parsear como Instant.
     */
    private static Instant parseAemetInstant(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String normalized = s.endsWith("UTC") ? s.substring(0, s.length() - 3) + "Z" : s;
            return Instant.parse(normalized);
        } catch (Exception ex) {
            return null;
        }
    }
}