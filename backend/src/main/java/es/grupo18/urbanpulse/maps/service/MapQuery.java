package es.grupo18.urbanpulse.maps.service;

import java.util.UUID;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.service.OperationalFilters;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Validated viewport. Large views are allowed at low zoom, including the whole province.
 *
 * @param minLat     southern latitude
 * @param minLon     western longitude
 * @param maxLat     northern latitude
 * @param maxLon     eastern longitude
 * @param zoom       map zoom (0 through 22)
 * @param filters selección común del visor o del panel
 * @param operational excluye toda visibilidad por titularidad o publicación
 */
public record MapQuery(double minLat, double minLon, double maxLat, double maxLon, int zoom,
        OperationalFilters filters, boolean operational) {

    /**
     * Consulta del visor ordinario con los dos filtros públicos.
     *
     * @param minLat latitud sur
     * @param minLon longitud oeste
     * @param maxLat latitud norte
     * @param maxLon longitud este
     * @param zoom nivel del mapa
     * @param status estado actual
     * @param categoryId categoría de la incidencia
     */
    public MapQuery(double minLat, double minLon, double maxLat, double maxLon, int zoom, IncidentStatus status,
            UUID categoryId) {
        this(minLat, minLon, maxLat, maxLon, zoom,
                new OperationalFilters(status, categoryId, null, null, null, null), false);
    }

    /** Checks WGS84 bounds, ordering and the maximum span at the requested zoom. */
    public MapQuery {
        filters.validate();
        if (!operational && (filters.from() != null || filters.priority() != null || filters.departmentId() != null)) {
            throw invalid("Los filtros operativos requieren scope=operational.");
        }
        if (!Double.isFinite(minLat) || !Double.isFinite(minLon) || !Double.isFinite(maxLat) || !Double.isFinite(maxLon)
                || minLat < -90 || maxLat > 90 || minLon < -180 || maxLon > 180 || minLat >= maxLat || minLon >= maxLon
                || zoom < 0 || zoom > 22) {
            throw invalid("Límites WGS84 o zoom no válidos.");
        }
        double maxSpan = Math.min(360, 1440.0 / Math.pow(2, zoom));
        if (maxLat - minLat > maxSpan || maxLon - minLon > maxSpan) {
            throw invalid("El rectángulo es demasiado grande para este zoom. Reduce el zoom o el área.");
        }
    }

    /**
     * Selects the aggregation scale for this zoom.
     *
     * @return grid cell width in metres, or zero for individual markers at zoom 18 and above
     */
    public double cellMeters() {
        return zoom >= 18 ? 0 : 100.0 * Math.pow(2, Math.max(0, 17 - zoom));
    }

    /**
     * Maps a validation failure to the HTTP contract.
     *
     * @param detail explanation of the invalid viewport or query parameter
     * @return the API error for an invalid map query
     */
    public static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", detail);
    }
}
