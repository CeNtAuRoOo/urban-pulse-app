package es.grupo18.urbanpulse.audit.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import es.grupo18.urbanpulse.audit.dto.*;
import es.grupo18.urbanpulse.audit.messaging.*;
import es.grupo18.urbanpulse.audit.model.StoredEvent;

/** SQL parametrizado con snapshots locales para página/total y agregaciones. */
@Repository
public class EventRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper mapper;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;
    private static final TypeReference<Map<String, String>> DETAILS = new TypeReference<>() { };

    public EventRepository(@Qualifier("auditJdbc") NamedParameterJdbcTemplate jdbc, JsonMapper mapper,
            @Qualifier("auditTransactions") JdbcTransactionManager manager) {
        this.jdbc = jdbc; this.mapper = mapper;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Devuelve después del commit. ON CONFLICT espera al ganador concurrente; nunca sobrescribe. */
    public boolean insert(AuditMessage e) {
        return Boolean.TRUE.equals(writes.execute(status -> {
            var args = new MapSqlParameterSource()
                .addValue("id", e.id()).addValue("schema", e.schemaVersion()).addValue("source", e.source())
                .addValue("action", e.action()).addValue("type", e.resourceType()).addValue("resource", e.resourceId())
                .addValue("actor", e.actorUserId()).addValue("report", e.reportId()).addValue("incident", e.incidentId())
                .addValue("occurred", Timestamp.from(e.occurredAt())).addValue("request", e.requestId())
                .addValue("summary", e.summary()).addValue("details", mapper.writeValueAsString(e.details()));
            int count = jdbc.update("""
                INSERT INTO audit_events (id,schema_version,source,action,resource_type,resource_id,actor_user_id,
                    report_id,incident_id,occurred_at,request_id,summary,details)
                VALUES (:id,:schema,:source,:action,:type,:resource,:actor,:report,:incident,:occurred,:request,:summary,cast(:details as jsonb))
                ON CONFLICT (id) DO NOTHING
                """, args);
            if (count == 0 && !find(e.id()).orElseThrow().content().equals(e))
                throw new InvalidEventException("EVENT_ID_CONFLICT");
            return count == 1;
        }));
    }

    public Optional<StoredEvent> find(UUID id) {
        return jdbc.query("SELECT * FROM audit_events WHERE id=:id", Map.of("id", id), this::row).stream().findFirst();
    }

    public PageDTO<EventDTO> list(EventFilter filter, int page, int size) {
        PageDTO.validate(page, size);
        var query = filter(filter);
        return reads.execute(status -> page(query, page, size, false));
    }

    public StatisticsDTO statistics(EventFilter filter) {
        var q = filter(filter);
        return reads.execute(status -> new StatisticsDTO(count(q), group(q, "action"), group(q, "resource_type"),
            group(q, "to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD')")));
    }

    private List<StatisticsDTO.Count> group(Query q, String expression) {
        return jdbc.query("SELECT " + expression + " AS key, count(*) AS n FROM audit_events WHERE " + q.where()
                + " GROUP BY 1 ORDER BY 1", q.args(), (r, n) -> new StatisticsDTO.Count(r.getString("key"), r.getLong("n")));
    }

    /** Filtra hechos comunicables antes de paginar; la transición inicial no duplica la derivación. */
    public PageDTO<EventDTO> history(UUID report, UUID incident, Instant since, int page, int size) {
        PageDTO.validate(page, size);
        var args = new MapSqlParameterSource("report", report).addValue("incident", incident).addValue("since", Timestamp.from(since));
        var q = new Query("""
            (resource_type='REPORT' AND resource_id=cast(:report as text) AND report_id=:report
                AND action IN ('REPORT_CREATED','REPORT_UPDATED','REPORT_REVIEWED','REPORT_INFORMATION_RESPONDED'))
            OR (resource_type='INCIDENT' AND incident_id=:incident AND occurred_at>=:since
                AND (action IN ('INCIDENT_PRIORITY_CHANGED','DEPARTMENT_REFERRED','DEPARTMENT_TRANSFERRED')
                  OR (schema_version=2 AND action='INCIDENT_STATUS_CHANGED' AND details->>'fromStatus'<>'PENDING'
                    AND details->>'toStatus' IN ('WORK_ASSIGNED','IN_PROGRESS','ASSIGNED_TO_DEPARTMENT','RESOLVED','CLOSED'))))
            """, args);
        return reads.execute(status -> page(q, page, size, true));
    }

    private PageDTO<EventDTO> page(Query q, int page, int size, boolean ascending) {
        long total = count(q);
        q.args().addValue("limit", size).addValue("offset", ((long) page - 1) * size);
        String direction = ascending ? " ASC" : " DESC";
        var data = jdbc.query("SELECT * FROM audit_events WHERE " + q.where() + " ORDER BY occurred_at" + direction
                + ",id" + direction + " LIMIT :limit OFFSET :offset", q.args(), this::row).stream().map(EventDTO::from).toList();
        return PageDTO.of(data, page, size, total);
    }
    private long count(Query q) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE " + q.where(), q.args(), Long.class));
    }
    private Query filter(EventFilter f) {
        var clauses = new ArrayList<String>();
        var args = new MapSqlParameterSource();
        add(clauses, args, "occurred_at>=:from", "from", f.fromDate() == null ? null : Timestamp.from(f.fromDate()));
        add(clauses, args, "occurred_at<=:to", "to", f.toDate() == null ? null : Timestamp.from(f.toDate()));
        add(clauses, args, "actor_user_id=:actor", "actor", f.actorId());
        add(clauses, args, "action=:action", "action", f.action());
        add(clauses, args, "resource_type=:type", "type", f.resourceType());
        add(clauses, args, "resource_id=:resource", "resource", f.resourceId());
        add(clauses, args, "report_id=:report", "report", f.reportId());
        add(clauses, args, "(incident_id=:incident OR (action='REPORT_REASSOCIATED' AND details->>'originIncidentId'=cast(:incident as text)))", "incident", f.incidentId());
        return new Query(clauses.isEmpty() ? "TRUE" : String.join(" AND ", clauses), args);
    }
    private static void add(List<String> clauses, MapSqlParameterSource args, String sql, String key, Object value) {
        if (value != null) { clauses.add(sql); args.addValue(key, value); }
    }
    private StoredEvent row(ResultSet r, int index) throws SQLException {
        return new StoredEvent(new AuditMessage(r.getObject("id", UUID.class), r.getInt("schema_version"),
            r.getString("source"), r.getString("action"), r.getString("resource_type"), r.getString("resource_id"),
            r.getObject("actor_user_id", UUID.class), r.getObject("report_id", UUID.class), r.getObject("incident_id", UUID.class),
            r.getTimestamp("occurred_at").toInstant(), r.getString("request_id"), r.getString("summary"),
            mapper.readValue(r.getString("details"), DETAILS)), r.getTimestamp("received_at").toInstant());
    }
    private record Query(String where, MapSqlParameterSource args) { }
}
