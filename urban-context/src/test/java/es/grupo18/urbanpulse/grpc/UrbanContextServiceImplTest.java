package es.grupo18.urbanpulse.urbancontext.grpc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;
import es.grupo18.urbanpulse.urbancontext.repository.FeatureRepository;
import es.grupo18.urbanpulse.urbancontext.service.ObservationFetchService;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import urban.context.v1.UrbanContext.Feature;
import urban.context.v1.UrbanContext.FeatureId;
import urban.context.v1.UrbanContext.GetFeatureRequest;
import urban.context.v1.UrbanContext.GetLatestObservationRequest;
import urban.context.v1.UrbanContext.GetObservationsRequest;
import urban.context.v1.UrbanContext.GetObservationsResponse;
import urban.context.v1.UrbanContext.ListDatasetsRequest;
import urban.context.v1.UrbanContext.ListDatasetsResponse;
import urban.context.v1.UrbanContext.LookupAdminAreaRequest;
import urban.context.v1.UrbanContext.LookupAdminAreaResponse;
import urban.context.v1.UrbanContext.Observation;
import urban.context.v1.UrbanContext.SearchFeaturesByGeomRequest;
import urban.context.v1.UrbanContext.SearchFeaturesResponse;

@ExtendWith(MockitoExtension.class)
class UrbanContextServiceImplTest {

    @Mock private FeatureRepository featureRepository;
    @Mock private DatasetRepository datasetRepository;
    @Mock private ObservationFetchService observationFetchService;

    @InjectMocks
    private UrbanContextServiceImpl service;

    private es.grupo18.urbanpulse.urbancontext.model.Feature feature(String id, String type) {
        var f = new es.grupo18.urbanpulse.urbancontext.model.Feature(id, "hidrantes", "N " + id, "agua");
        setField(f, "type", type);
        setField(f, "lat", 36.72);
        setField(f, "lon", -4.42);
        return f;
    }

    private ObservationDTO observationDto(String featureId) {
        return new ObservationDTO(
                1, featureId, 1, Instant.parse("2026-12-01T10:00:00Z"),
                22.5, 65.0, 12.0, 180.0, 0.0, 1013.2,
                Instant.parse("2026-12-01T10:05:00Z"));
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    @SuppressWarnings("unchecked")
    private <T> StreamObserver<T> observer() {
        return org.mockito.Mockito.mock(StreamObserver.class);
    }

    // --- features / datasets / admin area (sin cambios) ---

    @Test
    void getFeature_found_returns_proto() {
        when(featureRepository.findByFeatureId("f-1"))
                .thenReturn(Optional.of(feature("f-1", "hidrante")));
        StreamObserver<Feature> obs = observer();
        service.getFeature(GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("f-1").build()).build(), obs);
        ArgumentCaptor<Feature> captor = ArgumentCaptor.forClass(Feature.class);
        verify(obs).onNext(captor.capture());
        verify(obs).onCompleted();
        assertThat(captor.getValue().getName()).isEqualTo("N f-1");
    }

    @Test
    void getFeature_not_found_returns_NOT_FOUND() {
        when(featureRepository.findByFeatureId("missing")).thenReturn(Optional.empty());
        StreamObserver<Feature> obs = observer();
        service.getFeature(GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("missing").build()).build(), obs);
        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void getFeature_empty_id_returns_INVALID_ARGUMENT() {
        StreamObserver<Feature> obs = observer();
        service.getFeature(GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("").build()).build(), obs);
        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void searchFeaturesByGeom_returns_bounded_results() {
        when(featureRepository.findNearbyFeatures(eq(36.72), eq(-4.42), anyInt()))
                .thenReturn(List.of(feature("f-1", "hidrante")));
        StreamObserver<SearchFeaturesResponse> obs = observer();
        service.searchFeaturesByGeom(SearchFeaturesByGeomRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setMaxDistanceMeters(500).build(), obs);
        ArgumentCaptor<SearchFeaturesResponse> captor =
                ArgumentCaptor.forClass(SearchFeaturesResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
    }

    @Test
    void searchFeaturesByGeom_without_coordinates_returns_INVALID_ARGUMENT() {
        StreamObserver<SearchFeaturesResponse> obs = observer();
        service.searchFeaturesByGeom(SearchFeaturesByGeomRequest.newBuilder().build(), obs);
        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void listDatasets_only_active_by_default() {
        var d = new es.grupo18.urbanpulse.urbancontext.model.Dataset(
                "hidrantes", "Hidrantes", "ckan", "vectorial", true);
        when(datasetRepository.findByIdGreaterThanEqualAndIsActiveTrue(0)).thenReturn(List.of(d));
        StreamObserver<ListDatasetsResponse> obs = observer();
        service.listDatasets(ListDatasetsRequest.newBuilder()
                .setMinId(0).setIncludeInactive(false).build(), obs);
        ArgumentCaptor<ListDatasetsResponse> captor =
                ArgumentCaptor.forClass(ListDatasetsResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
    }

    @Test
    void lookupAdminArea_found_returns_found_true() {
        when(featureRepository.findContaining(eq(36.72), eq(-4.42), anyString()))
                .thenReturn(List.of(feature("b-1", "barrio")));
        StreamObserver<LookupAdminAreaResponse> obs = observer();
        service.lookupAdminArea(LookupAdminAreaRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setTargetType("barrio").build(), obs);
        ArgumentCaptor<LookupAdminAreaResponse> captor =
                ArgumentCaptor.forClass(LookupAdminAreaResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getFound()).isTrue();
    }

    @Test
    void lookupAdminArea_not_found_returns_found_false() {
        when(featureRepository.findContaining(anyDouble(), anyDouble(), anyString()))
                .thenReturn(List.of());
        StreamObserver<LookupAdminAreaResponse> obs = observer();
        service.lookupAdminArea(LookupAdminAreaRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setTargetType("distrito").build(), obs);
        ArgumentCaptor<LookupAdminAreaResponse> captor =
                ArgumentCaptor.forClass(LookupAdminAreaResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getFound()).isFalse();
    }

    // --- observations (fetch service) ---

    @Test
    void getObservations_returns_proto_response() {
        var page = new PageDTO<>(List.of(observationDto("29067")), 1, 20, 0);
        when(observationFetchService.listObservations(
                isNull(), isNull(), isNull(), eq(0), eq(20))).thenReturn(page);

        StreamObserver<GetObservationsResponse> obs = observer();
        service.getObservations(GetObservationsRequest.newBuilder()
                .setPage(0).setPageSize(20).build(), obs);

        ArgumentCaptor<GetObservationsResponse> captor =
                ArgumentCaptor.forClass(GetObservationsResponse.class);
        verify(obs).onNext(captor.capture());
        verify(obs).onCompleted();
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
        assertThat(captor.getValue().getObservations(0).getTemperatureCelsius()).isEqualTo(22.5);
    }

    @Test
    void getObservations_with_featureId_passes_to_fetch_service() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T23:59:59Z");
        var page = new PageDTO<>(List.of(observationDto("29067")), 1, 20, 0);
        when(observationFetchService.listObservations("29067", from, to, 0, 20))
                .thenReturn(page);

        StreamObserver<GetObservationsResponse> obs = observer();
        service.getObservations(GetObservationsRequest.newBuilder()
                .setFeatureId("29067")
                .setFromTimestamp(from.toString())
                .setToTimestamp(to.toString())
                .setPage(0).setPageSize(20).build(), obs);

        ArgumentCaptor<GetObservationsResponse> captor =
                ArgumentCaptor.forClass(GetObservationsResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
    }

    @Test
    void getObservations_invalid_timestamp_returns_INVALID_ARGUMENT() {
        StreamObserver<GetObservationsResponse> obs = observer();
        service.getObservations(GetObservationsRequest.newBuilder()
                .setFromTimestamp("not-a-date").build(), obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void getObservations_AEMET_404_returns_NOT_FOUND() {
        when(observationFetchService.listObservations(
                eq("99999"), isNull(), isNull(), eq(0), eq(20)))
                .thenThrow(new ApiException(404, "Estación no encontrada: 99999"));

        StreamObserver<GetObservationsResponse> obs = observer();
        service.getObservations(GetObservationsRequest.newBuilder()
                .setFeatureId("99999").setPage(0).setPageSize(20).build(), obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void getLatestObservation_found_returns_proto() {
        when(observationFetchService.getLatest("29067")).thenReturn(observationDto("29067"));

        StreamObserver<Observation> obs = observer();
        service.getLatestObservation(GetLatestObservationRequest.newBuilder()
                .setFeatureId("29067").build(), obs);

        ArgumentCaptor<Observation> captor = ArgumentCaptor.forClass(Observation.class);
        verify(obs).onNext(captor.capture());
        verify(obs).onCompleted();
        assertThat(captor.getValue().getFeatureId()).isEqualTo("29067");
        assertThat(captor.getValue().getTemperatureCelsius()).isEqualTo(22.5);
    }

    @Test
    void getLatestObservation_not_found_returns_NOT_FOUND() {
        when(observationFetchService.getLatest("missing"))
                .thenThrow(new ApiException(404, "No hay observaciones: missing"));

        StreamObserver<Observation> obs = observer();
        service.getLatestObservation(GetLatestObservationRequest.newBuilder()
                .setFeatureId("missing").build(), obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void getLatestObservation_empty_featureId_returns_INVALID_ARGUMENT() {
        StreamObserver<Observation> obs = observer();
        service.getLatestObservation(GetLatestObservationRequest.newBuilder()
                .setFeatureId("").build(), obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(((StatusRuntimeException) captor.getValue()).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }
}