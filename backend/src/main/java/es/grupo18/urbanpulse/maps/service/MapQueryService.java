package es.grupo18.urbanpulse.maps.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.incidents.service.IncidentVisibility;
import es.grupo18.urbanpulse.maps.dto.MapFeatureDTO;
import es.grupo18.urbanpulse.maps.dto.MapIncidentsDTO;
import es.grupo18.urbanpulse.maps.repository.MapIncidentRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.DatabaseFailure;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/** Compone una vista del mapa con los permisos y los datos de la misma instantánea. */
@Service
@RequiredArgsConstructor
public class MapQueryService {

    private final OperationMetrics metrics;
    private final IncidentVisibility visibility;
    private final MapIncidentRepository incidents;
    private final MapTitlePolicy titles;

    /**
     * Consulta las posiciones autorizadas y calcula los totales antes de devolver la vista.
     *
     * @param actor        sujeto autenticado
     * @param tokenVersion versión de seguridad del JWT
     * @param query        filtros y ventana geográfica
     * @return marcadores y agrupaciones de las incidencias visibles
     * @throws ApiException si la consulta supera el límite de resultados o de tiempo
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
    public MapIncidentsDTO find(UUID actor, long tokenVersion, MapQuery query) {
        try {
            var access = query.operational() ? visibility.operational(actor, tokenVersion)
                    : visibility.authorize(actor, tokenVersion);
            var rows = metrics.measure("map_query", () -> incidents.find(query, access));
            if (rows.size() > MapIncidentRepository.MAX_FEATURES) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "MAP_RESULT_LIMIT",
                        "Hay demasiados elementos. Reduce el área o el zoom para agrupar más.");
            }
            var items = rows.stream().map(row -> {
                var coordinates = new MapFeatureDTO.Coordinates(row.latitude(), row.longitude());
                if (row.incidentCount() > 1) {
                    return (MapFeatureDTO) new MapFeatureDTO.ClusterFeature("CLUSTER", row.bucket(), coordinates,
                            row.incidentCount());
                }
                var category = row.categoryId() == null ? null
                        : new MapFeatureDTO.Category(row.categoryId(), row.categoryName());
                return new MapFeatureDTO.IncidentFeature("INCIDENT", row.id(), titles.visibleTitle(row.id()), category,
                        row.status(), row.priority(), row.createdAt(), coordinates,
                        row.exact() ? "EXACT" : "APPROXIMATE", row.canRead());
            }).toList();
            return new MapIncidentsDTO(items, items.size(), rows.stream().mapToLong(r -> r.incidentCount()).sum());
        } catch (RuntimeException failure) {
            if (DatabaseFailure.classify(failure) != DatabaseFailure.TIMEOUT)
                throw failure;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAP_QUERY_TIMEOUT",
                    "Consulta temporalmente no disponible. Reduce el área o vuelve a intentarlo.");
        }
    }
}
