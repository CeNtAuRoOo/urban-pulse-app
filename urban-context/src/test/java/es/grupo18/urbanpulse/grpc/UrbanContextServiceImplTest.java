package es.grupo18.urbanpulse.urbancontext.grpc;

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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;
import es.grupo18.urbanpulse.urbancontext.repository.FeatureRepository;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import urban.context.v1.UrbanContext.Feature;
import urban.context.v1.UrbanContext.FeatureId;
import urban.context.v1.UrbanContext.GetFeatureRequest;
import urban.context.v1.UrbanContext.ListDatasetsRequest;
import urban.context.v1.UrbanContext.ListDatasetsResponse;
import urban.context.v1.UrbanContext.LookupAdminAreaRequest;
import urban.context.v1.UrbanContext.LookupAdminAreaResponse;
import urban.context.v1.UrbanContext.SearchFeaturesByGeomRequest;
import urban.context.v1.UrbanContext.SearchFeaturesResponse;

@ExtendWith(MockitoExtension.class)
class UrbanContextServiceImplTest {

    @Mock
    private FeatureRepository featureRepository;

    @Mock
    private DatasetRepository datasetRepository;

    @InjectMocks
    private UrbanContextServiceImpl service;

    private es.grupo18.urbanpulse.urbancontext.model.Feature feature(String id, String type) {
        es.grupo18.urbanpulse.urbancontext.model.Feature f =
                new es.grupo18.urbanpulse.urbancontext.model.Feature(id, "hidrantes", "N " + id, "agua");
        setField(f, "type", type);
        setField(f, "lat", 36.72);
        setField(f, "lon", -4.42);
        return f;
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> StreamObserver<T> observer() {
        return org.mockito.Mockito.mock(StreamObserver.class);
    }

    @Test
    void getFeature_found_returns_proto() {
        when(featureRepository.findByFeatureId("f-1"))
                .thenReturn(Optional.of(feature("f-1", "hidrante")));
        StreamObserver<Feature> obs = observer();

        GetFeatureRequest req = GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("f-1").build())
                .build();
        service.getFeature(req, obs);

        ArgumentCaptor<Feature> captor = ArgumentCaptor.forClass(Feature.class);
        verify(obs).onNext(captor.capture());
        verify(obs).onCompleted();
        assertThat(captor.getValue().getName()).isEqualTo("N f-1");
        assertThat(captor.getValue().getType()).isEqualTo("hidrante");
        assertThat(captor.getValue().getLat(0)).isEqualTo(36.72);
    }

    @Test
    void getFeature_not_found_returns_NOT_FOUND() {
        when(featureRepository.findByFeatureId("missing")).thenReturn(Optional.empty());
        StreamObserver<Feature> obs = observer();

        GetFeatureRequest req = GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("missing").build())
                .build();
        service.getFeature(req, obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        assertThat(captor.getValue()).isInstanceOf(StatusRuntimeException.class);
        StatusRuntimeException sre = (StatusRuntimeException) captor.getValue();
        assertThat(sre.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void getFeature_empty_id_returns_INVALID_ARGUMENT() {
        StreamObserver<Feature> obs = observer();
        GetFeatureRequest req = GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId("").build())
                .build();
        service.getFeature(req, obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        StatusRuntimeException sre = (StatusRuntimeException) captor.getValue();
        assertThat(sre.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void searchFeaturesByGeom_returns_bounded_results() {
        when(featureRepository.findNearbyFeatures(eq(36.72), eq(-4.42), anyInt()))
                .thenReturn(List.of(feature("f-1", "hidrante")));
        StreamObserver<SearchFeaturesResponse> obs = observer();

        SearchFeaturesByGeomRequest req = SearchFeaturesByGeomRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setMaxDistanceMeters(500).build();
        service.searchFeaturesByGeom(req, obs);

        ArgumentCaptor<SearchFeaturesResponse> captor =
                ArgumentCaptor.forClass(SearchFeaturesResponse.class);
        verify(obs).onNext(captor.capture());
        verify(obs).onCompleted();
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
        assertThat(captor.getValue().getFeaturesList()).hasSize(1);
    }

    @Test
    void searchFeaturesByGeom_without_coordinates_returns_INVALID_ARGUMENT() {
        StreamObserver<SearchFeaturesResponse> obs = observer();
        SearchFeaturesByGeomRequest req = SearchFeaturesByGeomRequest.newBuilder().build();
        service.searchFeaturesByGeom(req, obs);

        ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
        verify(obs).onError(captor.capture());
        StatusRuntimeException sre = (StatusRuntimeException) captor.getValue();
        assertThat(sre.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void listDatasets_only_active_by_default() {
        es.grupo18.urbanpulse.urbancontext.model.Dataset d =
                new es.grupo18.urbanpulse.urbancontext.model.Dataset(
                        "hidrantes", "Hidrantes", "ckan", "vectorial", true);
        when(datasetRepository.findByIdGreaterThanEqualAndIsActiveTrue(0)).thenReturn(List.of(d));

        StreamObserver<ListDatasetsResponse> obs = observer();
        ListDatasetsRequest req = ListDatasetsRequest.newBuilder()
                .setMinId(0).setIncludeInactive(false).build();
        service.listDatasets(req, obs);

        ArgumentCaptor<ListDatasetsResponse> captor =
                ArgumentCaptor.forClass(ListDatasetsResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getTotal()).isEqualTo(1);
        assertThat(captor.getValue().getDatasets(0).getDatasetId()).isEqualTo("hidrantes");
    }

    @Test
    void lookupAdminArea_found_returns_found_true() {
        when(featureRepository.findContaining(eq(36.72), eq(-4.42), anyString()))
                .thenReturn(List.of(feature("b-1", "barrio")));

        StreamObserver<LookupAdminAreaResponse> obs = observer();
        LookupAdminAreaRequest req = LookupAdminAreaRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setTargetType("barrio").build();
        service.lookupAdminArea(req, obs);

        ArgumentCaptor<LookupAdminAreaResponse> captor =
                ArgumentCaptor.forClass(LookupAdminAreaResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getFound()).isTrue();
        assertThat(captor.getValue().getAdminArea().getName()).isEqualTo("N b-1");
    }

    @Test
    void lookupAdminArea_not_found_returns_found_false() {
        when(featureRepository.findContaining(anyDouble(), anyDouble(), anyString()))
                .thenReturn(List.of());

        StreamObserver<LookupAdminAreaResponse> obs = observer();
        LookupAdminAreaRequest req = LookupAdminAreaRequest.newBuilder()
                .addLat(36.72).addLon(-4.42).setTargetType("distrito").build();
        service.lookupAdminArea(req, obs);

        ArgumentCaptor<LookupAdminAreaResponse> captor =
                ArgumentCaptor.forClass(LookupAdminAreaResponse.class);
        verify(obs).onNext(captor.capture());
        assertThat(captor.getValue().getFound()).isFalse();
    }
}