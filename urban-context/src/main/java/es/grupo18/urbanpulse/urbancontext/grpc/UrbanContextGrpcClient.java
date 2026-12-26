package es.grupo18.urbanpulse.urbancontext.grpc;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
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
import urban.context.v1.UrbanContextServiceGrpc;

/**
 * Cliente gRPC hacia el microservicio de contexto urbano.
 *
 * Host/puerto configurables (DD-005 §7.6):
 *   urban-context.grpc.host=urban-context
 *   urban-context.grpc.port=9090
 */
@Service
public class UrbanContextGrpcClient {

    @Value("${urban-context.grpc.host:localhost}")
    private String grpcHost;

    @Value("${urban-context.grpc.port:9090}")
    private int grpcPort;

    private ManagedChannel channel;
    private UrbanContextServiceGrpc.UrbanContextServiceBlockingStub blockingStub;

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder
                .forAddress(grpcHost, grpcPort)
                .usePlaintext()
                .build();
        this.blockingStub = UrbanContextServiceGrpc.newBlockingStub(channel);
    }

    // --- features ---

    public Feature getFeature(String featureId) {
        GetFeatureRequest request = GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId(featureId).build())
                .build();
        return blockingStub.getFeature(request);
    }

    public SearchFeaturesResponse searchByCoordinates(double lat, double lon) {
        SearchFeaturesByGeomRequest request = SearchFeaturesByGeomRequest.newBuilder()
                .addLat(lat).addLon(lon)
                .setMaxDistanceMeters(100).build();
        return blockingStub.searchFeaturesByGeom(request);
    }

    // --- datasets ---

    public ListDatasetsResponse listDatasets(int minId, boolean includeInactive) {
        ListDatasetsRequest request = ListDatasetsRequest.newBuilder()
                .setMinId(minId).setIncludeInactive(includeInactive).build();
        return blockingStub.listDatasets(request);
    }

    // --- admin area ---

    public LookupAdminAreaResponse lookupAdminArea(double lat, double lon, String targetType) {
        LookupAdminAreaRequest request = LookupAdminAreaRequest.newBuilder()
                .addLat(lat).addLon(lon)
                .setTargetType(targetType == null ? "" : targetType).build();
        return blockingStub.lookupAdminArea(request);
    }

    // --- observations (AEMET) ---

    /**
     * Lista observaciones con filtros opcionales.
     *
     * @param featureId  identificador de estación AEMET (opcional)
     * @param fromIso    inicio del rango en ISO-8601 (opcional)
     * @param toIso      fin del rango en ISO-8601 (opcional)
     * @param page       0-indexado
     * @param pageSize   1..500 (default 20 si <= 0)
     */
    public GetObservationsResponse getObservations(String featureId,
                                                   String fromIso,
                                                   String toIso,
                                                   int page,
                                                   int pageSize) {
        GetObservationsRequest.Builder b = GetObservationsRequest.newBuilder();
        if (featureId != null && !featureId.isEmpty()) b.setFeatureId(featureId);
        if (fromIso != null && !fromIso.isEmpty()) b.setFromTimestamp(fromIso);
        if (toIso != null && !toIso.isEmpty()) b.setToTimestamp(toIso);
        b.setPage(page);
        if (pageSize > 0) b.setPageSize(pageSize);
        return blockingStub.getObservations(b.build());
    }

    /**
     * Última observación registrada para una estación AEMET.
     * Lanza StatusRuntimeException NOT_FOUND si no hay observaciones.
     */
    public Observation getLatestObservation(String featureId) {
        GetLatestObservationRequest req = GetLatestObservationRequest.newBuilder()
                .setFeatureId(featureId == null ? "" : featureId)
                .build();
        return blockingStub.getLatestObservation(req);
    }

    @PreDestroy
    public void shutdown() {
        if (channel != null) {
            channel.shutdown();
        }
    }
}