package es.grupo18.urbanpulse.urbancontext.grpc;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;
import es.grupo18.urbanpulse.urbancontext.repository.FeatureRepository;
import es.grupo18.urbanpulse.urbancontext.service.ObservationFetchService;
import es.grupo18.urbanpulse.urbancontext.service.ObservationService;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import urban.context.v1.UrbanContext.Dataset;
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

@Service
public class UrbanContextServiceImpl
        extends UrbanContextServiceGrpc.UrbanContextServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(UrbanContextServiceImpl.class);

    public static final int MAX_RESULTS = 500;
    public static final int DEFAULT_PAGE_SIZE = 20;

    private final FeatureRepository featureRepository;
    private final DatasetRepository datasetRepository;
    /** Sustituye al antiguo ObservationService: ahora dispara fetch on-demand. */
    private final ObservationFetchService observationFetchService;

    public UrbanContextServiceImpl(FeatureRepository featureRepository,
                                   DatasetRepository datasetRepository,
                                   ObservationFetchService observationFetchService) {
        this.featureRepository = featureRepository;
        this.datasetRepository = datasetRepository;
        this.observationFetchService = observationFetchService;
    }

    // --- converters ---

    private Feature toProto(es.grupo18.urbanpulse.urbancontext.model.Feature e) {
        Feature.Builder b = Feature.newBuilder()
                .setId(FeatureId.newBuilder().setId(safe(e.getFeatureId())).build())
                .setName(safe(e.getName()))
                .setType(safe(e.getType()))
                .setCategory(safe(e.getCategory()));
        if (e.getLat() != null) b.addLat(e.getLat());
        if (e.getLon() != null) b.addLon(e.getLon());
        Map<String, Object> attrs = e.getAttributes();
        if (attrs != null) {
            attrs.forEach((k, v) -> b.putAttributes(k, v == null ? "" : v.toString()));
        }
        b.setSourceVersion(e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : "");
        return b.build();
    }

    private Dataset toProto(es.grupo18.urbanpulse.urbancontext.model.Dataset d) {
        int protoId = (d.getId() == null) ? 0 : d.getId();
        return Dataset.newBuilder()
                .setId(protoId)
                .setDatasetId(safe(d.getDatasetId()))
                .setName(safe(d.getName()))
                .setDescription(safe(d.getDescription()))
                .setSourceType(safe(d.getSourceType()))
                .setDataType(safe(d.getDataType()))
                .setIsActive(Boolean.TRUE.equals(d.getIsActive()))
                .build();
    }

    private Observation toProto(ObservationDTO d) {
        Observation.Builder b = Observation.newBuilder();
        if (d.getId() != null) b.setId(d.getId());
        b.setFeatureId(safe(d.getFeatureId()));
        if (d.getDatasetId() != null) b.setDatasetId(d.getDatasetId());
        if (d.getTimestamp() != null) b.setTimestamp(d.getTimestamp().toString());
        if (d.getTemperatureCelsius() != null) b.setTemperatureCelsius(d.getTemperatureCelsius());
        if (d.getHumidityPercent() != null) b.setHumidityPercent(d.getHumidityPercent());
        if (d.getWindSpeedKmh() != null) b.setWindSpeedKmh(d.getWindSpeedKmh());
        if (d.getWindDirectionDegrees() != null) b.setWindDirectionDegrees(d.getWindDirectionDegrees());
        if (d.getPrecipitationMm() != null) b.setPrecipitationMm(d.getPrecipitationMm());
        if (d.getPressureHpa() != null) b.setPressureHpa(d.getPressureHpa());
        if (d.getCreatedAt() != null) b.setCreatedAt(d.getCreatedAt().toString());
        return b.build();
    }

    private static String safe(String s) { return s == null ? "" : s; }

    private static Instant parseInstantOrNull(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Timestamp inválido (ISO-8601): " + s, ex);
        }
    }

    // --- RPCs existentes ---

    @Override
    public void getFeature(GetFeatureRequest request, StreamObserver<Feature> obs) {
        String id = request.getFeatureId().getId();
        if (id == null || id.isEmpty()) {
            obs.onError(ApiError.invalidArgument("featureId requerido"));
            return;
        }
        try {
            var entity = featureRepository.findByFeatureId(id).orElse(null);
            if (entity == null) {
                obs.onError(Status.NOT_FOUND
                        .withDescription("Feature no encontrada: " + id).asRuntimeException());
                return;
            }
            obs.onNext(toProto(entity));
            obs.onCompleted();
        } catch (Exception ex) {
            log.error("getFeature error", ex);
            obs.onError(ApiError.internal("GET_FEATURE_ERROR", ex.getMessage()));
        }
    }

    @Override
    public void searchFeaturesByGeom(SearchFeaturesByGeomRequest request,
                                     StreamObserver<SearchFeaturesResponse> obs) {
        if (request.getLatCount() == 0 || request.getLonCount() == 0) {
            obs.onError(ApiError.invalidArgument("lat/lon requeridos"));
            return;
        }
        double lat = request.getLat(0);
        double lon = request.getLon(0);
        int maxDist = request.getMaxDistanceMeters() > 0 ? request.getMaxDistanceMeters() : 100;
        try {
            List<es.grupo18.urbanpulse.urbancontext.model.Feature> entities =
                    featureRepository.findNearbyFeatures(lat, lon, maxDist);
            List<es.grupo18.urbanpulse.urbancontext.model.Feature> bounded =
                    entities.size() > MAX_RESULTS ? entities.subList(0, MAX_RESULTS) : entities;

            SearchFeaturesResponse.Builder rb = SearchFeaturesResponse.newBuilder();
            bounded.forEach(e -> rb.addFeatures(toProto(e)));
            rb.setTotal(bounded.size()).setPage(1).setPageSize(MAX_RESULTS);

            obs.onNext(rb.build());
            obs.onCompleted();
        } catch (Exception ex) {
            log.error("searchFeaturesByGeom error", ex);
            obs.onError(ApiError.internal("SEARCH_FEATURES_ERROR", ex.getMessage()));
        }
    }

    @Override
    public void listDatasets(ListDatasetsRequest request,
                             StreamObserver<ListDatasetsResponse> obs) {
        try {
            int minId = request.getMinId();
            boolean includeInactive = request.getIncludeInactive();
            List<es.grupo18.urbanpulse.urbancontext.model.Dataset> entities = includeInactive
                    ? datasetRepository.findByIdGreaterThanEqual(minId)
                    : datasetRepository.findByIdGreaterThanEqualAndIsActiveTrue(minId);

            ListDatasetsResponse.Builder rb = ListDatasetsResponse.newBuilder();
            entities.forEach(d -> rb.addDatasets(toProto(d)));
            rb.setTotal(entities.size());

            obs.onNext(rb.build());
            obs.onCompleted();
        } catch (Exception ex) {
            log.error("listDatasets error", ex);
            obs.onError(ApiError.internal("LIST_DATASETS_ERROR", ex.getMessage()));
        }
    }

    @Override
    public void lookupAdminArea(LookupAdminAreaRequest request,
                                StreamObserver<LookupAdminAreaResponse> obs) {
        if (request.getLatCount() == 0 || request.getLonCount() == 0) {
            obs.onError(ApiError.invalidArgument("lat/lon requeridos"));
            return;
        }
        double lat = request.getLat(0);
        double lon = request.getLon(0);
        String targetType = request.getTargetType().isEmpty() ? null : request.getTargetType();
        try {
            List<es.grupo18.urbanpulse.urbancontext.model.Feature> entities =
                    featureRepository.findContaining(lat, lon, targetType);
            LookupAdminAreaResponse.Builder rb = LookupAdminAreaResponse.newBuilder();
            if (entities.isEmpty()) {
                rb.setFound(false);
            } else {
                rb.setFound(true).setAdminArea(toProto(entities.get(0)));
            }
            obs.onNext(rb.build());
            obs.onCompleted();
        } catch (Exception ex) {
            log.error("lookupAdminArea error", ex);
            obs.onError(ApiError.internal("LOOKUP_ADMIN_AREA_ERROR", ex.getMessage()));
        }
    }

    // --- RPCs observaciones (fetch on-demand) ---

    @Override
    public void getObservations(GetObservationsRequest request,
                                StreamObserver<GetObservationsResponse> obs) {
        try {
            String featureId = request.getFeatureId().isEmpty() ? null : request.getFeatureId();
            Instant from;
            Instant to;
            try {
                from = parseInstantOrNull(request.getFromTimestamp());
                to = parseInstantOrNull(request.getToTimestamp());
            } catch (IllegalArgumentException ex) {
                obs.onError(ApiError.invalidArgument(ex.getMessage()));
                return;
            }

            int page = Math.max(0, request.getPage());
            int pageSize = request.getPageSize() > 0
                    ? Math.min(request.getPageSize(), ObservationService.MAX_PAGE_SIZE)
                    : DEFAULT_PAGE_SIZE;

            PageDTO<ObservationDTO> result =
                    observationFetchService.listObservations(featureId, from, to, page, pageSize);

            GetObservationsResponse.Builder rb = GetObservationsResponse.newBuilder();
            result.getContent().forEach(dto -> rb.addObservations(toProto(dto)));
            rb.setTotal((int) result.getTotal())
              .setPage(result.getPage())
              .setPageSize(result.getPageSize());

            obs.onNext(rb.build());
            obs.onCompleted();
        } catch (es.grupo18.urbanpulse.urbancontext.exception.ApiException ex) {
            if (ex.getStatus().value() == 404) {
                obs.onError(Status.NOT_FOUND.withDescription(ex.getMessage()).asRuntimeException());
            } else if (ex.getStatus().is4xxClientError()) {
                obs.onError(ApiError.invalidArgument(ex.getMessage()));
            } else {
                obs.onError(ApiError.internal("GET_OBSERVATIONS_ERROR", ex.getMessage()));
            }
        } catch (Exception ex) {
            log.error("getObservations error", ex);
            obs.onError(ApiError.internal("GET_OBSERVATIONS_ERROR", ex.getMessage()));
        }
    }

    @Override
    public void getLatestObservation(GetLatestObservationRequest request,
                                     StreamObserver<Observation> obs) {
        String featureId = request.getFeatureId();
        if (featureId == null || featureId.isEmpty()) {
            obs.onError(ApiError.invalidArgument("featureId requerido"));
            return;
        }
        try {
            ObservationDTO dto = observationFetchService.getLatest(featureId);
            obs.onNext(toProto(dto));
            obs.onCompleted();
        } catch (es.grupo18.urbanpulse.urbancontext.exception.ApiException ex) {
            if (ex.getStatus().value() == 404) {
                obs.onError(Status.NOT_FOUND.withDescription(ex.getMessage()).asRuntimeException());
            } else if (ex.getStatus().is4xxClientError()) {
                obs.onError(ApiError.invalidArgument(ex.getMessage()));
            } else {
                obs.onError(ApiError.internal("GET_LATEST_OBSERVATION_ERROR", ex.getMessage()));
            }
        } catch (Exception ex) {
            log.error("getLatestObservation error", ex);
            obs.onError(ApiError.internal("GET_LATEST_OBSERVATION_ERROR", ex.getMessage()));
        }
    }
}