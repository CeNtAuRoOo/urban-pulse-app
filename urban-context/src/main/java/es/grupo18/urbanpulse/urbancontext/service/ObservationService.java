package es.grupo18.urbanpulse.urbancontext.service;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Observation;
import es.grupo18.urbanpulse.urbancontext.repository.ObservationRepository;

/**
 * Servicio de lecturas de observaciones AEMET (DD-005 §7.2.1 y §7.3).
 *
 * La ingesta (escritura) la realiza el proceso Python; este servicio solo lee.
 */
@Service
@Transactional(readOnly = true)
public class ObservationService {

    public static final int MAX_PAGE_SIZE = 500;

    private final ObservationRepository observationRepository;

    public ObservationService(ObservationRepository observationRepository) {
        this.observationRepository = observationRepository;
    }

    /**
     * Listado paginado con filtros opcionales:
     *   - featureId: identificador de estación AEMET (p. ej. "29067").
     *   - from/to:   rango temporal (Instant). Si se da uno solo, se aplica ese límite.
     *   - page/size: paginación 0-indexada, size <= MAX_PAGE_SIZE.
     */
    public PageDTO<ObservationDTO> listObservations(String featureId,
                                                    Instant from,
                                                    Instant to,
                                                    Integer page,
                                                    int size) {
        validatePagination(page, size);
        if (from != null && to != null && from.isAfter(to)) {
            throw new ApiException(400, "from must be <= to");
        }

        Pageable pageable = PageRequest.of(page, size);
        Page<Observation> result;

        boolean hasFeature = featureId != null && !featureId.isEmpty();
        if (hasFeature && from != null && to != null) {
            result = observationRepository.findByFeatureIdAndTimestampBetween(featureId, from, to, pageable);
        } else if (hasFeature) {
            result = observationRepository.findByFeatureId(featureId, pageable);
        } else if (from != null && to != null) {
            result = observationRepository.findByTimestampBetween(from, to, pageable);
        } else {
            result = observationRepository.findAll(pageable);
        }

        List<ObservationDTO> dtos = result.getContent().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
        return new PageDTO<>(dtos, result.getTotalElements(), result.getSize(), result.getNumber());
    }

    public ObservationDTO getObservationById(Integer id) {
        Observation o = observationRepository.findById(id)
                .orElseThrow(() -> new ApiException(404, "Observation no encontrada: " + id));
        return toDTO(o);
    }

    public ObservationDTO getLatestForFeature(String featureId) {
        if (featureId == null || featureId.isEmpty()) {
            throw new ApiException(400, "featureId requerido");
        }
        Observation o = observationRepository.findFirstByFeatureIdOrderByTimestampDesc(featureId)
                .orElseThrow(() -> new ApiException(404,
                        "No hay observaciones para la estación: " + featureId));
        return toDTO(o);
    }

    private void validatePagination(Integer page, int size) {
        if (page == null || page < 0) {
            throw new ApiException(400, "page debe ser >= 0");
        }
        if (size <= 0 || size > MAX_PAGE_SIZE) {
            throw new ApiException(400, "size debe estar entre 1 y " + MAX_PAGE_SIZE);
        }
    }

    public ObservationDTO toDTO(Observation o) {
        return new ObservationDTO(
                o.getId(),
                o.getFeatureId(),
                o.getDatasetId(),
                o.getTimestamp(),
                o.getTemperatureCelsius(),
                o.getHumidityPercent(),
                o.getWindSpeedKmh(),
                o.getWindDirectionDegrees(),
                o.getPrecipitationMm(),
                o.getPressureHpa(),
                o.getCreatedAt());
    }
}