package es.grupo18.urbanpulse.urbancontext.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Observation;
import es.grupo18.urbanpulse.urbancontext.repository.ObservationRepository;

@ExtendWith(MockitoExtension.class)
class ObservationServiceTest {

    @Mock
    private ObservationRepository observationRepository;

    @InjectMocks
    private ObservationService observationService;

    private Observation obs(String featureId, Instant ts) {
        Observation o = new Observation(featureId, ts);
        o.setDatasetId(1);
        o.setTemperatureCelsius(22.5);
        o.setHumidityPercent(65.0);
        o.setWindSpeedKmh(12.0);
        return o;
    }

    @Test
    void listObservations_no_filters_uses_findAll() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        Pageable pr = PageRequest.of(0, 20);
        Page<Observation> page = new PageImpl<>(List.of(obs("29067", ts)), pr, 1);
        when(observationRepository.findAll(pr)).thenReturn(page);

        PageDTO<ObservationDTO> result = observationService.listObservations(null, null, null, 0, 20);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getFeatureId()).isEqualTo("29067");
    }

    @Test
    void listObservations_by_featureId() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        Pageable pr = PageRequest.of(0, 20);
        Page<Observation> page = new PageImpl<>(List.of(obs("29067", ts)), pr, 1);
        when(observationRepository.findByFeatureId("29067", pr)).thenReturn(page);

        PageDTO<ObservationDTO> result =
                observationService.listObservations("29067", null, null, 0, 20);

        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void listObservations_by_featureId_and_range() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T23:59:59Z");
        Pageable pr = PageRequest.of(0, 20);
        Page<Observation> page = new PageImpl<>(List.of(obs("29067", ts)), pr, 1);
        when(observationRepository.findByFeatureIdAndTimestampBetween("29067", from, to, pr))
                .thenReturn(page);

        PageDTO<ObservationDTO> result =
                observationService.listObservations("29067", from, to, 0, 20);

        assertThat(result.getTotal()).isEqualTo(1);
    }

    @Test
    void listObservations_range_without_featureId() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T23:59:59Z");
        Pageable pr = PageRequest.of(0, 20);
        Page<Observation> page = new PageImpl<>(List.of(obs("29067", ts)), pr, 1);
        when(observationRepository.findByTimestampBetween(from, to, pr)).thenReturn(page);

        PageDTO<ObservationDTO> result =
                observationService.listObservations(null, from, to, 0, 20);

        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void listObservations_from_after_to_throws_400() {
        Instant from = Instant.parse("2026-12-02T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");

        assertThatThrownBy(() -> observationService.listObservations(null, from, to, 0, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void listObservations_invalid_page_throws_400() {
        assertThatThrownBy(() -> observationService.listObservations(null, null, null, -1, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void listObservations_invalid_size_throws_400() {
        assertThatThrownBy(() -> observationService.listObservations(null, null, null, 0, 0))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
        assertThatThrownBy(() -> observationService
                .listObservations(null, null, null, 0, ObservationService.MAX_PAGE_SIZE + 1))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void getObservationById_found() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        Observation o = obs("29067", ts);
        when(observationRepository.findById(42)).thenReturn(Optional.of(o));

        ObservationDTO dto = observationService.getObservationById(42);

        assertThat(dto.getFeatureId()).isEqualTo("29067");
        assertThat(dto.getTemperatureCelsius()).isEqualTo(22.5);
    }

    @Test
    void getObservationById_not_found_throws_404() {
        when(observationRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> observationService.getObservationById(999))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    @Test
    void getLatestForFeature_found() {
        Instant ts = Instant.parse("2026-12-01T10:00:00Z");
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("29067"))
                .thenReturn(Optional.of(obs("29067", ts)));

        ObservationDTO dto = observationService.getLatestForFeature("29067");

        assertThat(dto.getFeatureId()).isEqualTo("29067");
        assertThat(dto.getTimestamp()).isEqualTo(ts);
    }

    @Test
    void getLatestForFeature_not_found_throws_404() {
        when(observationRepository.findFirstByFeatureIdOrderByTimestampDesc("missing"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> observationService.getLatestForFeature("missing"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    @Test
    void getLatestForFeature_empty_id_throws_400() {
        assertThatThrownBy(() -> observationService.getLatestForFeature(""))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }
}