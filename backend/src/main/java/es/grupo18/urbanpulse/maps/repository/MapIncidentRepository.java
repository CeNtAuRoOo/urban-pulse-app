package es.grupo18.urbanpulse.maps.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.maps.service.MapQuery;
import es.grupo18.urbanpulse.maps.service.MapVisibilityPolicy.Access;

/**
 * PostgreSQL autoriza la posición antes del filtro espacial y del agrupamiento. La titularidad de un reporte validado
 * da precisión exacta, pero no concede por sí misma el detalle privado del expediente.
 */
@Repository
public class MapIncidentRepository {

    /**
     * Para un lector sin acceso global, permite precisión por coordinación, trabajo vigente o reporte propio validado.
     */
    private static final String EXACT_SCOPE = """
            (exists (select 1 from reports own where own.incident_id = i.id
                      and own.reporter_user_id = :actor and own.status = 'VALIDATED')
             or i.id in (select incident_id from active_work_technicians where user_id=:actor)
             or exists (select 1 from department_memberships m join departments d on d.id = m.department_id
                        where m.department_id = i.assigned_department_id and d.active and m.left_at is null
                          and m.user_id = :actor and m.role_code = 'DEPARTMENT_COORDINATOR'))
            """;

    /** Máximo de elementos gráficos por respuesta, sin contar el centinela. */
    public static final int MAX_FEATURES = 1000;
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Configura el límite de tiempo exclusivamente para las consultas de Mapas.
     *
     * @param dataSource origen PostgreSQL de la aplicación
     */
    public MapIncidentRepository(DataSource dataSource) {
        // Dedicated template: never change timeout/maxRows for other modules.
        var template = new JdbcTemplate(dataSource);
        template.setQueryTimeout(5);
        jdbc = new NamedParameterJdbcTemplate(template);
    }

    /**
     * Agrupa por la posición autorizada tras aplicar límites, filtros y derechos vigentes.
     *
     * @param query  área, zoom y filtros de clasificación
     * @param access identidad y facultad de acceso global comprobadas en la transacción
     * @return una fila por marcador o grupo, con un posible elemento centinela
     */
    public List<Row> find(MapQuery query, Access access) {
        var selection = selection(query, access);
        return jdbc.query(selection.sql(), selection.args(),
                (rs, n) -> new Row(rs.getString("bucket"), rs.getLong("incident_count"), rs.getObject("id", UUID.class),
                        rs.getObject("category_id", UUID.class), rs.getString("category_name"),
                        IncidentStatus.valueOf(rs.getString("status")),
                        rs.getString("priority") == null ? null : IncidentPriority.valueOf(rs.getString("priority")),
                        rs.getTimestamp("created_at").toInstant(), rs.getBoolean("exact"), rs.getBoolean("can_read"),
                        rs.getDouble("latitude"), rs.getDouble("longitude")));
    }

    /** Sentencia y parámetros que se ejecutan juntos para la ventana y el alcance dados. */
    record Selection(String sql, MapSqlParameterSource args) {
    }

    static Selection selection(MapQuery query, Access access) {
        var args = new MapSqlParameterSource().addValue("actor", access.actor()).addValue("global", access.global())
                .addValue("minLat", query.minLat()).addValue("minLon", query.minLon())
                .addValue("maxLat", query.maxLat()).addValue("maxLon", query.maxLon())
                .addValue("cell", query.cellMeters()).addValue("zoom", query.zoom());
        String filters = "";
        if (query.status() != null) {
            filters += " AND i.status = :status";
            args.addValue("status", query.status().name());
        }
        if (query.categoryId() != null) {
            filters += " AND i.category_id = :category";
            args.addValue("category", query.categoryId());
        }
        String exactScope = access.global() ? "true" : EXACT_SCOPE;
        String exact = exactMarkers(exactScope, filters);
        String publicCtes = access.global() ? "" : publicCells(filters);
        String visible = access.global() ? exact : exact + """
                 UNION ALL
                SELECT c.id, c.category_id, c.status, c.priority, c.created_at, false AS exact,
                    NULL::float8 AS latitude, NULL::float8 AS longitude, cells.p
                FROM public_candidates c
                JOIN public_cells cells USING (privacy_x, privacy_y)
                WHERE cells.p <@ box(map_xy_v1(:minLat, :minLon), map_xy_v1(:maxLat, :maxLon))
                """;
        String sql = """
                WITH %s visible AS MATERIALIZED (%s),
                bucketed AS (
                    SELECT id, CASE WHEN :cell = 0 THEN 'i:' || id::text
                        ELSE 'g1:' || :zoom || ':' || floor(p[0] / NULLIF(:cell, 0))::bigint
                            || ':' || floor(p[1] / NULLIF(:cell, 0))::bigint END AS bucket
                    FROM visible
                ), groups AS (
                    SELECT bucket, count(*) AS incident_count, min(id::text)::uuid AS representative
                    FROM bucketed GROUP BY bucket
                )
                SELECT g.bucket, g.incident_count, v.id, v.category_id, c.name AS category_name,
                    v.status, v.priority, v.created_at, v.exact,
                    (:global or v.id in (select incident_id from active_work_technicians where user_id=:actor)
                       or exists(select from incidents i join department_memberships m on m.department_id=i.assigned_department_id
                          join departments d on d.id=m.department_id where i.id=v.id and d.active and m.left_at is null
                          and m.user_id=:actor and m.role_code='DEPARTMENT_COORDINATOR')) as can_read,
                    CASE WHEN v.exact THEN v.latitude ELSE map_lat_v1(v.p) END AS latitude,
                    CASE WHEN v.exact THEN v.longitude ELSE map_lon_v1(v.p) END AS longitude
                FROM groups g JOIN visible v ON v.id = g.representative
                LEFT JOIN categories c ON c.id = v.category_id
                ORDER BY g.bucket COLLATE "C"
                LIMIT 1001
                """
                .formatted(publicCtes, visible);
        return new Selection(sql, args);
    }

    /**
     * Bounds candidates conservatively, then evaluates the unchanged public-location function exactly once per privacy
     * cell. Materialization keeps PostgreSQL from pushing that expensive expression back into a per-incident
     * projection.
     *
     * A cell centre is at most 50*sqrt(2) metres from its original point. If the centre is outside the province, its
     * nearest boundary is no farther than that original point inside the province. Hence the complete displacement is
     * at most 100*sqrt(2) metres; 150 metres also accommodates numerical tolerance. The expanded exact bbox is ONLY a
     * superset prefilter. Visibility in the response is decided exclusively by cells.p and the requested public bbox.
     */
    private static String publicCells(String filters) {
        return """
                public_candidates AS MATERIALIZED (
                    SELECT i.id, i.category_id, i.status, i.priority, i.created_at,
                        i.latitude, i.longitude,
                        floor((map_xy_v1(i.latitude, i.longitude))[0] / 100)::bigint AS privacy_x,
                        floor((map_xy_v1(i.latitude, i.longitude))[1] / 100)::bigint AS privacy_y
                    FROM incidents i
                    WHERE i.merged_into_id IS NULL AND NOT %s
                        AND EXISTS (SELECT 1 FROM reports r
                            WHERE r.incident_id = i.id AND r.status = 'VALIDATED')
                        AND map_in_malaga_v1(i.latitude, i.longitude)
                        AND map_xy_v1(i.latitude, i.longitude) <@ box(
                            map_xy_v1(:minLat, :minLon) - point(150, 150),
                            map_xy_v1(:maxLat, :maxLon) + point(150, 150))
                        %s
                ), public_representatives AS MATERIALIZED (
                    SELECT DISTINCT ON (privacy_x, privacy_y)
                        privacy_x, privacy_y, latitude, longitude
                    FROM public_candidates
                    ORDER BY privacy_x, privacy_y, id
                ), public_cells AS MATERIALIZED (
                    SELECT privacy_x, privacy_y, map_public_point_v1(latitude, longitude) AS p
                    FROM public_representatives
                ),
                """.formatted(EXACT_SCOPE, filters);
    }

    /**
     * Selecciona las ubicaciones operativas autorizadas dentro del viewport.
     *
     * @param scope   predicado de precisión global, coordinación, ejecución o titularidad validada
     * @param filters filtros internos de clasificación con valores enlazados
     * @return consulta de marcadores exactos, uno por expediente operativo
     */
    private static String exactMarkers(String scope, String filters) {
        return """
                SELECT i.id, i.category_id, i.status, i.priority, i.created_at, true AS exact,
                       i.latitude, i.longitude, map_xy_v1(i.latitude, i.longitude) AS p
                FROM incidents i
                WHERE i.merged_into_id IS NULL AND (%s)
                  AND map_in_malaga_v1(i.latitude, i.longitude)
                  AND map_xy_v1(i.latitude, i.longitude) <@ box(map_xy_v1(:minLat, :minLon), map_xy_v1(:maxLat, :maxLon))
                """
                .formatted(scope) + filters;
    }

    /**
     * Fila espacial que contiene exclusivamente las coordenadas autorizadas del representante.
     *
     * @param bucket        clave de agrupación
     * @param incidentCount expedientes visibles del grupo
     * @param id            UUID del representante
     * @param categoryId    categoría del representante
     * @param categoryName  nombre visible de la categoría
     * @param status        estado operativo
     * @param priority      prioridad vigente
     * @param createdAt     fecha de alta del expediente
     * @param canRead       acceso al expediente por ámbito global, coordinación o ejecución vigente
     * @param exact         permiso para ver la posición operativa exacta
     * @param latitude      latitud visible
     * @param longitude     longitud visible
     */
    public record Row(String bucket, long incidentCount, UUID id, UUID categoryId, String categoryName,
            IncidentStatus status, IncidentPriority priority, Instant createdAt, boolean exact, boolean canRead,
            double latitude, double longitude) {
    }
}
