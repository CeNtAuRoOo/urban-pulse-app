package es.grupo18.urbanpulse.urban_context.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.postgresql.util.PSQLException;

import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.urban_context.dto.NearbyAssets;
import es.grupo18.urbanpulse.urban_context.dto.UrbanAssetDTO;
import es.grupo18.urbanpulse.urban_context.mappers.UrbanAssetMapper;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRepository;

/** Catálogo secuencial y selección independiente de activos por proximidad. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UrbanAssetService {

    private static final double MAX_RADIUS_METERS = 5000.0;
    private static final double MIN_RADIUS_METERS = 1.0;
    private final UrbanAssetRepository assets;
    private final UrbanAssetMapper mapper;
    private final CursorCodec cursors;

    /**
     * Abre o continúa el catálogo filtrado por origen en orden de identificador.
     *
     * @param subject  titular de la consulta
     * @param type     origen opcional, ignorando blancos exteriores
     * @param cursor   continuación para el mismo titular, filtro y tamaño
     * @param pageSize tamaño de la página de catálogo, entre 1 y 500
     * @return activos en orden de ID ascendente y continuación si hay otra fila
     */
    public CursorPage<UrbanAssetDTO> catalog(UUID subject, String type, String cursor, int pageSize) {
        String source = normalizeType(type);
        var window = cursors.catalog(cursor, pageSize, subject, source);
        var rows = assets.searchBySourceTable(source, window.number() == null ? 0 : window.number(), window.limit());
        return window.catalogPage(rows, row -> row.id()).map(mapper::toDTO);
    }

    /**
     * Devuelve los activos cercanos e indica si existen más dentro del radio.
     *
     * @param type         filtro de origen
     * @param latitude     latitud WGS84
     * @param longitude    longitud WGS84
     * @param radiusMeters distancia máxima a la geometría completa
     * @return selección por distancia con indicación de exceso
     * @throws ApiException si faltan coordenadas, están fuera de rango o no admiten la proyección
     */
    public NearbyAssets nearby(String type, Double latitude, Double longitude, Double radiusMeters) {
        if (latitude == null || longitude == null || radiusMeters == null) {
            throw invalid("latitude, longitude y radiusMeters deben enviarse juntos.");
        }
        validateProximity(latitude, longitude, radiusMeters);
        int limit = UrbanAssetRepository.MAX_RESULTS;
        try {
            var rows = assets.searchByProximity(normalizeType(type), longitude, latitude, radiusMeters, limit + 1);
            return new NearbyAssets(rows.stream().limit(limit).map(mapper::toDTO).toList(), rows.size() > limit);
        } catch (DataAccessException failure) {
            // PROJ_ERR_COORD_TRANSFM_OUTSIDE_PROJECTION_DOMAIN. PostGIS 3.6 usa XX000 para otros
            // errores internos también. Solo se traduce la firma de la transformación de este punto.
            if (failure.getMostSpecificCause() instanceof PSQLException sql && "XX000".equals(sql.getSQLState())
                    && sql.getServerErrorMessage() != null) {
                String diagnostic = sql.getServerErrorMessage().getMessage();
                if (diagnostic != null && diagnostic.startsWith("transform: ") && diagnostic.endsWith(" (2050)")) {
                    throw invalid("La coordenada no admite la proyección EPSG:25830.");
                }
            }
            throw failure;
        }
    }

    private static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", detail);
    }

    private static String normalizeType(String type) {
        if (type == null)
            return null;
        String trimmed = type.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > 64 || trimmed.codePoints()
                .anyMatch(code -> Character.isISOControl(code) || (code >= 0xD800 && code <= 0xDFFF))) {
            throw invalid("type admite hasta 64 puntos Unicode válidos, sin controles interiores.");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void validateProximity(double latitude, double longitude, double radiusMeters) {
        if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw invalid("latitude debe estar en [-90, 90].");
        }
        if (!Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw invalid("longitude debe estar en [-180, 180].");
        }
        if (!Double.isFinite(radiusMeters) || radiusMeters < MIN_RADIUS_METERS || radiusMeters > MAX_RADIUS_METERS) {
            throw invalid("radiusMeters debe estar en [1, 5000].");
        }
    }
}
