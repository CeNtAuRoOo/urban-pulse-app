package es.grupo18.urbanpulse.incidents.repository;

import java.sql.Timestamp;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import es.grupo18.urbanpulse.incidents.service.IncidentVisibility.Access;
import es.grupo18.urbanpulse.incidents.service.OperationalFilters;

/** Predicados sobre incidents i. Ninguna unión multiplica el expediente por los permisos del lector. */
public final class OperationalSelection {

    /** Acceso privado sin rol global. Ser titular de un reporte solo modifica el visor ciudadano. */
    public static final String LOCAL = """
            (i.id in (select incident_id from active_work_technicians where user_id=:actor)
             or exists (select from department_memberships m join departments d on d.id=m.department_id
                        where m.department_id=i.assigned_department_id and d.active and m.left_at is null
                          and m.user_id=:actor and m.role_code='DEPARTMENT_COORDINATOR'))
            """;

    private OperationalSelection() {
    }

    /**
     * Excluye las incidencias absorbidas y restringe las demás al ámbito vigente del lector.
     *
     * @param access facultades persistidas en la instantánea de lectura
     * @param f      selección validada del panel
     * @param args   parámetros enlazados a la consulta JDBC
     * @return condición completa para el listado y los indicadores
     */
    public static String where(Access access, OperationalFilters f, MapSqlParameterSource args) {
        args.addValue("actor", access.actor());
        return "i.merged_into_id is null and " + (access.global() ? "true" : LOCAL) + filters(f, args);
    }

    /**
     * Añade los filtros de clasificación, departamento y fecha a una selección ya autorizada.
     *
     * @param f    condiciones solicitadas
     * @param args parámetros JDBC de la lectura
     * @return restricciones adicionales con límite superior exclusivo al inicio del día siguiente
     */
    public static String filters(OperationalFilters f, MapSqlParameterSource args) {
        String sql = "";
        if (f.status() != null) {
            sql += " and i.status=:status";
            args.addValue("status", f.status().name());
        }
        if (f.categoryId() != null) {
            sql += " and i.category_id=:category";
            args.addValue("category", f.categoryId());
        }
        if (f.priority() != null) {
            sql += " and i.priority=:priority";
            args.addValue("priority", f.priority().name());
        }
        if (f.departmentId() != null) {
            sql += " and i.assigned_department_id=:department";
            args.addValue("department", f.departmentId());
        }
        if (f.from() != null) {
            sql += " and i.created_at>=:start and i.created_at<:end";
            args.addValue("start", Timestamp.from(f.from().atStartOfDay(OperationalFilters.ZONE).toInstant()));
            args.addValue("end", Timestamp.from(f.to().plusDays(1).atStartOfDay(OperationalFilters.ZONE).toInstant()));
        }
        return sql;
    }
}
