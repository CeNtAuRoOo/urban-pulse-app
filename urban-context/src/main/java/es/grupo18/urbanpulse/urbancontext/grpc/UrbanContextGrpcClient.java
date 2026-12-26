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
import urban.context.v1.UrbanContext.ListDatasetsRequest;
import urban.context.v1.UrbanContext.ListDatasetsResponse;
import urban.context.v1.UrbanContext.LookupAdminAreaRequest;
import urban.context.v1.UrbanContext.LookupAdminAreaResponse;
import urban.context.v1.UrbanContext.SearchFeaturesByGeomRequest;
import urban.context.v1.UrbanContext.SearchFeaturesResponse;
import urban.context.v1.UrbanContextServiceGrpc;

/**
 * Cliente gRPC hacia el microservicio de contexto urbano.
 *
 * Host y puerto configurables vía propiedades (DD-005 §7.6: separación
 * de configuración por entorno):
 *   urban-context.grpc.host=context-service
 *   urban-context.grpc.port=50051
 */
@Service
public class UrbanContextGrpcClient {

    @Value("${urban-context.grpc.host:localhost}")
    private String grpcHost;

    @Value("${urban-context.grpc.port:50051}")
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

    public Feature getFeature(String featureId) {
        GetFeatureRequest request = GetFeatureRequest.newBuilder()
                .setFeatureId(FeatureId.newBuilder().setId(featureId).build())
                .build();
        return blockingStub.getFeature(request);
    }

    public SearchFeaturesResponse searchByCoordinates(double lat, double lon) {
        SearchFeaturesByGeomRequest request = SearchFeaturesByGeomRequest.newBuilder()
                .addLat(lat)
                .addLon(lon)
                .setMaxDistanceMeters(100)
                .build();
        return blockingStub.searchFeaturesByGeom(request);
    }

    public ListDatasetsResponse listDatasets(int minId, boolean includeInactive) {
        ListDatasetsRequest request = ListDatasetsRequest.newBuilder()
                .setMinId(minId)
                .setIncludeInactive(includeInactive)
                .build();
        return blockingStub.listDatasets(request);
    }

    public LookupAdminAreaResponse lookupAdminArea(double lat, double lon, String targetType) {
        LookupAdminAreaRequest request = LookupAdminAreaRequest.newBuilder()
                .addLat(lat)
                .addLon(lon)
                .setTargetType(targetType == null ? "" : targetType)
                .build();
        return blockingStub.lookupAdminArea(request);
    }

    @PreDestroy
    public void shutdown() {
        if (channel != null) {
            channel.shutdown();
        }
    }
}