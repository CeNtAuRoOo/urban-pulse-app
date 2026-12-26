package es.grupo18.urbanpulse.urbancontext.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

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

@ExtendWith(MockitoExtension.class)
class ObservationFetchServiceTest {

    @Mock private ObservationRepository observationRepository;
    @Mock private DatasetRepository datasetRepository;
    @Mock private ObservationService observationService;
    @Mock private AemetClient aemetClient;

    private AemetProperties props;

    private ObservationFetchService service;

    private void initService() {
        this.props = new AemetProperties(
                "https://opendata.aemet.es/opendata/api",
                "test-key",
                Duration.ofMinutes(30),
                Duration.ofSeconds(5));
        this.service = new ObservationFetchService(
                observationRepository, datasetRepository,
                observationService, aemetClient, props);
    }

    private AemetObservation raw(String idema, String fint, Double ta) {
        return new AemetObservation(idema, fint, ta, 65.0, 10.0, 180.0, 0.0, 1013.0);
    }

    private Observation cachedFresh(String featureId) {
        Observation o = new Observation(featureId, Instant.parse("2026-12-26T10:00:00Z"));
        // createdAt reciente → caché fresca
        setField(o, "createdAt", Instant.now().minus(Duration.ofMinutes(5)));
        return o;
    }

    private Observation cachedStale(String featureId) {
        Observation o = new Observation(featureId, Instant.parse("2026-12-25T10:00:00Z"));
        setField(o, "createdAt", Instant.now().minus(Duration.ofHours(2)));
        return o;
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private Dataset aemetDataset() {
        Dataset d = new Dataset("aemet-observations", "AEMET",
                "AEMET", "JSON", true);
        setField(d, "id", 42);
        return d;
    }

    // ------------------------------------------------------------------
    // Cache fresh → no llama a AEMET
    // ------------------------------------------------------------------

    @Test
    void listObservations_cache_fresh_skips_AEMET() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(cachedFresh("29067")));
        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(), 0, 20, 0);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(page);

        PageDTO<ObservationDTO> result =
                service.listObservations("29067", null, null, 0, 20);

        verify(aemetClient, never()).fetchStation(any());
        assertThat(result).isNotNull();
    }

    // ------------------------------------------------------------------
    // Cache stale → llama a AEMET, persiste, devuelve
    // ------------------------------------------------------------------

    @Test
    void listObservations_cache_stale_triggers_fetch_and_persists() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(cachedStale("29067")));
        when(aemetClient.fetchStation("29067")).thenReturn(List.of(
                raw("29067", "2026-12-26T10:00:00UTC", 22.5),
                raw("29067", "2026-12-26T11:00:00UTC", 23.1)));
        when(datasetRepository.findByDatasetId("aemet-observations"))
                .thenReturn(Optional.of(aemetDataset()));
        when(observationRepository.existsByFeatureIdAndTimestamp(eq("29067"), any()))
                .thenReturn(false);

        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(), 0, 20, 0);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(page);

        service.listObservations("29067", null, null, 0, 20);

        verify(aemetClient, times(1)).fetchStation("29067");
        ArgumentCaptor<Observation> captor = ArgumentCaptor.forClass(Observation.class);
        verify(observationRepository, times(2)).save(captor.capture());

        List<Observation> saved = captor.getAllValues();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getFeatureId()).isEqualTo("29067");
        assertThat(saved.get(0).getDatasetId()).isEqualTo(42);
        assertThat(saved.get(0).getTemperatureCelsius()).isEqualTo(22.5);
        // vv=10 m/s → 36 km/h
        assertThat(saved.get(0).getWindSpeedKmh()).isEqualTo(36.0);
        assertThat(saved.get(1).getTimestamp())
                .isEqualTo(Instant.parse("2026-12-26T11:00:00Z"));
    }

    @Test
    void listObservations_cache_miss_triggers_fetch() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.empty());
        when(aemetClient.fetchStation("29067")).thenReturn(List.of(
                raw("29067", "2026-12-26T10:00:00UTC", 20.0)));
        when(datasetRepository.findByDatasetId("aemet-observations"))
                .thenReturn(Optional.of(aemetDataset()));
        when(observationRepository.existsByFeatureIdAndTimestamp(eq("29067"), any()))
                .thenReturn(false);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(new PageDTO<>(List.of(), 0, 20, 0));

        service.listObservations("29067", null, null, 0, 20);

        verify(aemetClient, times(1)).fetchStation("29067");
        verify(observationRepository, times(1)).save(any());
    }

    // ------------------------------------------------------------------
    // Deduplicación: no inserta si ya existe (featureId, timestamp)
    // ------------------------------------------------------------------

    @Test
    void storeAll_deduplicates_existing_observations() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.empty());
        when(aemetClient.fetchStation("29067")).thenReturn(List.of(
                raw("29067", "2026-12-26T10:00:00UTC", 22.5)));
        when(datasetRepository.findByDatasetId("aemet-observations"))
                .thenReturn(Optional.of(aemetDataset()));
        when(observationRepository.existsByFeatureIdAndTimestamp(
                eq("29067"), eq(Instant.parse("2026-12-26T10:00:00Z")))).thenReturn(true);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(new PageDTO<>(List.of(), 0, 20, 0));

        service.listObservations("29067", null, null, 0, 20);

        verify(observationRepository, never()).save(any());
    }

    // ------------------------------------------------------------------
    // Fallback a caché si AEMET falla
    // ------------------------------------------------------------------

    @Test
    void listObservations_AEMET_unavailable_falls_back_to_cache() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(cachedStale("29067")));
        when(aemetClient.fetchStation("29067"))
                .thenThrow(new RuntimeException("timeout"));
        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(), 0, 20, 0);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(page);

        // No lanza: cae a la caché (stale pero válida)
        assertThat(service.listObservations("29067", null, null, 0, 20)).isNotNull();
    }

    @Test
    void listObservations_AEMET_404_propagates() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("99999"))
                .thenReturn(Optional.empty());
        when(aemetClient.fetchStation("99999"))
                .thenThrow(new ApiException(404, "Estación AEMET no encontrada: 99999"));

        assertThatThrownBy(() ->
                service.listObservations("99999", null, null, 0, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    // ------------------------------------------------------------------
    // Sin featureId → no fetch
    // ------------------------------------------------------------------

    @Test
    void listObservations_without_featureId_does_not_fetch() {
        initService();
        when(observationService.listObservations(eq(null), any(), any(), eq(0), eq(20)))
                .thenReturn(new PageDTO<>(List.of(), 0, 20, 0));

        service.listObservations(null, null, null, 0, 20);

        verify(aemetClient, never()).fetchStation(any());
    }

    // ------------------------------------------------------------------
    // getLatest
    // ------------------------------------------------------------------

    @Test
    void getLatest_empty_featureId_throws_400() {
        initService();
        assertThatThrownBy(() -> service.getLatest(""))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void getLatest_fetches_when_stale() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(cachedStale("29067")));
        when(aemetClient.fetchStation("29067")).thenReturn(List.of());
        when(observationService.getLatestForFeature("29067")).thenReturn(
                new ObservationDTO(1, "29067", 42, Instant.now(), 22.5,
                        65.0, 12.0, 180.0, 0.0, 1013.0, Instant.now()));

        ObservationDTO result = service.getLatest("29067");
        assertThat(result.getTemperatureCelsius()).isEqualTo(22.5);
        verify(aemetClient, times(1)).fetchStation("29067");
    }

    @Test
    void getLatest_fresh_cache_skips_fetch() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(cachedFresh("29067")));
        when(observationService.getLatestForFeature("29067")).thenReturn(
                new ObservationDTO(1, "29067", 42, Instant.now(), 22.5,
                        65.0, 12.0, 180.0, 0.0, 1013.0, Instant.now()));

        service.getLatest("29067");
        verify(aemetClient, never()).fetchStation(any());
    }

    // ------------------------------------------------------------------
    // Payload de AEMET con campos opcionales null
    // ------------------------------------------------------------------

    @Test
    void storeAll_skips_observations_with_invalid_timestamp() {
        initService();
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.empty());
        when(aemetClient.fetchStation("29067")).thenReturn(List.of(
                new AemetObservation("29067", "not-a-timestamp", 22.0, 65.0, 10.0, 180.0, 0.0, 1013.0),
                raw("29067", "2026-12-26T10:00:00UTC", 22.5)));
        when(datasetRepository.findByDatasetId("aemet-observations"))
                .thenReturn(Optional.of(aemetDataset()));
        when(observationRepository.existsByFeatureIdAndTimestamp(eq("29067"), any()))
                .thenReturn(false);
        when(observationService.listObservations(eq("29067"), any(), any(), eq(0), eq(20)))
                .thenReturn(new PageDTO<>(List.of(), 0, 20, 0));

        service.listObservations("29067", null, null, 0, 20);

        // Solo se guarda el que tiene timestamp válido
        verify(observationRepository, times(1)).save(any());
    }
}