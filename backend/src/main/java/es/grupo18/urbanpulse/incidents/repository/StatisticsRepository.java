package es.grupo18.urbanpulse.incidents.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO;
import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO.Bucket;
import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO.Day;
import es.grupo18.urbanpulse.incidents.service.IncidentVisibility.Access;
import es.grupo18.urbanpulse.incidents.service.OperationalFilters;

/** Una sola consulta. Solo las distribuciones acotadas y los totales salen de PostgreSQL. */
@Repository
@RequiredArgsConstructor
public class StatisticsRepository {
    private final NamedParameterJdbcTemplate jdbc;

    private static final String QUERY = """
            with cohort as materialized (
              select i.id, i.status, i.priority, i.category_id, i.assigned_department_id, i.created_at,
                     (i.created_at at time zone :zone)::date as day
              from incidents i where %s
            ), first_resolution as (
              select h.incident_id, min(h.changed_at) as resolved
              from incident_status_changes h join cohort c on c.id=h.incident_id
              where h.to_status='RESOLVED' and h.changed_at>=c.created_at
              group by h.incident_id
            ), totals as (
              select count(*) as total, count(*) filter(where status not in ('RESOLVED','CLOSED')) as active,
                     count(*) filter(where status not in ('RESOLVED','CLOSED')
                                       and priority in ('HIGH','CRITICAL')) as urgent,
                     count(resolved) as sample,
                     round(avg(extract(epoch from resolved-created_at))/3600, 3) as hours,
                     max(day) as last_day
              from cohort left join first_resolution r on r.incident_id=id
            ), counts as (
              select case when grouping(status)=0 then 'status' when grouping(priority)=0 then 'priority'
                          when grouping(category_id)=0 then 'category' else 'department' end as dimension,
                     coalesce(status,priority,category_id::text,assigned_department_id::text) as key,
                     count(*) as n
              from cohort group by grouping sets ((status),(priority),(category_id),(assigned_department_id))
            ), ranked as (
              select *, key is not null and row_number() over
                (partition by dimension, key is null order by n desc,key collate "C") > 12 as other
              from counts
            ), buckets as (
              select dimension, case when not other then key end as key, other, sum(n)::bigint as n
              from ranked group by dimension, other, case when not other then key end
            ), period as (
              select coalesce(cast(:fromDay as date),last_day-29) as start_day,
                     coalesce(cast(:toDay as date),last_day) as end_day from totals
            ), days as (
              select start_day+offset_day as day from period, generate_series(0,end_day-start_day) offset_day
            ), results as (
              select b.*, coalesce(c.name,d.name) as name from buckets b
              left join categories c on b.dimension='category' and c.id::text=b.key
              left join departments d on b.dimension='department' and d.id::text=b.key
              union all
              select 'date', to_char(day,'YYYY-MM-DD'), false, count(i.id), null
              from days left join cohort i using(day) group by day
            )
            select statement_timestamp() as calculated, t.*, r.*
            from totals t left join results r on true
            order by dimension,other,case when dimension<>'date' then n end desc,key collate "C"
            """;

    /**
     * Calcula los indicadores y la primera resolución sin multiplicar las incidencias por sus transiciones.
     *
     * @param access  permisos actuales
     * @param filters filtros normalizados
     * @return distribución de la cohorte, incluida la muestra de resolución
     */
    public StatisticsDTO calculate(Access access, OperationalFilters filters) {
        var args = new MapSqlParameterSource().addValue("zone", OperationalFilters.ZONE.getId())
                .addValue("fromDay", filters.from()).addValue("toDay", filters.to());
        return jdbc.query(QUERY.formatted(OperationalSelection.where(access, filters, args)), args,
                StatisticsRepository::read);
    }

    private static StatisticsDTO read(ResultSet rs) throws SQLException {
        if (!rs.next())
            throw new SQLException("Falta la fila de totales.");
        var calculated = rs.getTimestamp("calculated").toInstant();
        long total = rs.getLong("total"), active = rs.getLong("active"), urgent = rs.getLong("urgent");
        long sample = rs.getLong("sample");
        var hours = rs.getBigDecimal("hours");
        List<Bucket> status = new ArrayList<>(), priority = new ArrayList<>();
        List<Bucket> category = new ArrayList<>(), department = new ArrayList<>();
        List<Day> days = new ArrayList<>();
        do {
            String key = rs.getString("key");
            long count = rs.getLong("n");
            var bucket = new Bucket(key, rs.getString("name"), rs.getBoolean("other"), count);
            switch (rs.getString("dimension")) {
            case null -> { /* Sin datos ni periodo explícito. */ }
            case "status" -> status.add(bucket);
            case "priority" -> priority.add(bucket);
            case "category" -> category.add(bucket);
            case "department" -> department.add(bucket);
            case "date" -> days.add(new Day(LocalDate.parse(key), count));
            default -> throw new SQLException("Dimensión desconocida.");
            }
        } while (rs.next());
        return new StatisticsDTO(calculated, total, active, urgent, sample, hours, List.copyOf(status),
                List.copyOf(priority), List.copyOf(category), List.copyOf(department), List.copyOf(days));
    }
}
