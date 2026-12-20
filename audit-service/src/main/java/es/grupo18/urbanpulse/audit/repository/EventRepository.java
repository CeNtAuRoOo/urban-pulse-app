package es.grupo18.urbanpulse.audit.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import es.grupo18.urbanpulse.audit.dto.EventDTO;
import es.grupo18.urbanpulse.audit.dto.EventFilter;
import es.grupo18.urbanpulse.audit.dto.StatisticsDTO;
import es.grupo18.urbanpulse.audit.messaging.AuditMessage;
import es.grupo18.urbanpulse.audit.messaging.InvalidEventException;
import es.grupo18.urbanpulse.audit.model.StoredEvent;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consultas parametrizadas por clave y agregaciones sobre el registro propio de auditoría.
 */
@Repository
public class EventRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper mapper;
    private final TransactionTemplate writes;
    private static final TypeReference<Map<String, String>> DETAILS = new TypeReference<>() {
    };

    /**
     * Separa cada intento de escritura del trabajo del consumidor y de otras transacciones.
     *
     * @param jdbc    acceso a la base de auditoría con el usuario ordinario
     * @param mapper  conversión de los detalles del hecho a JSON
     * @param manager gestor de transacciones de esa misma conexión
     */
    public EventRepository(@Qualifier("auditJdbc") NamedParameterJdbcTemplate jdbc, JsonMapper mapper,
            @Qualifier("auditTransactions") JdbcTransactionManager manager) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Inserta en una transacción independiente READ COMMITTED. Un conflicto espera al escritor concurrente y compara el
     * sobre y los detalles almacenados sin alterar la primera recepción. Solo se entrega el resultado después del
     * commit. Un fallo SQL impide confirmar el mensaje.
     *
     * @param e mensaje validado para la cola de origen
     * @return true en la primera inserción, false para el mismo UUID con contenido idéntico
     * @throws InvalidEventException si el UUID existente pertenece a un mensaje de contenido diferente
     */
    public boolean insert(AuditMessage e) {
        return Boolean.TRUE.equals(writes.execute(status -> {
            var args = new MapSqlParameterSource().addValue("id", e.id()).addValue("schema", e.schemaVersion())
                    .addValue("source", e.source()).addValue("action", e.action()).addValue("type", e.resourceType())
                    .addValue("resource", e.resourceId()).addValue("actor", e.actorUserId())
                    .addValue("report", e.reportId()).addValue("incident", e.incidentId())
                    .addValue("occurred", Timestamp.from(e.occurredAt())).addValue("request", e.requestId())
                    .addValue("summary", e.summary()).addValue("details", mapper.writeValueAsString(e.details()));
            int count = jdbc.update(
                    """
                            INSERT INTO audit_events (id,schema_version,source,action,resource_type,resource_id,actor_user_id,
                                report_id,incident_id,occurred_at,request_id,summary,details)
                            VALUES (:id,:schema,:source,:action,:type,:resource,:actor,:report,:incident,:occurred,:request,:summary,cast(:details as jsonb))
                            ON CONFLICT (id) DO NOTHING
                            """,
                    args);
            if (count == 0 && !find(e.id()).orElseThrow().content().equals(e))
                throw new InvalidEventException("EVENT_ID_CONFLICT");
            return count == 1;
        }));
    }

    /**
     * Recupera el contenido que permite comprobar la igualdad de una reentrega.
     *
     * @param id UUID del hecho
     * @return hecho con fecha de recepción, o vacío si aún no consta en el registro
     */
    public Optional<StoredEvent> find(UUID id) {
        return jdbc.query("SELECT * FROM audit_events WHERE id=:id", Map.of("id", id), this::row).stream().findFirst();
    }

    /**
     * Aplica el filtro antes del ancla estricta por fecha y UUID descendentes.
     *
     * @param filter criterios ya validados de la consulta general
     * @param window continuación ligada al sujeto y al filtro, o primera ventana
     * @return página limitada sin recuento del registro
     */
    public CursorPage<EventDTO> list(EventFilter filter, CursorCodec.Window window) {
        return page(filter(filter), window, false);
    }

    /**
     * Cuenta en una sentencia todos los hechos del intervalo inclusivo y agrupa por días UTC sin rellenar huecos.
     *
     * @param filter los mismos predicados que en el registro, con ambos extremos y hasta 31 fechas UTC
     * @return total exacto y recuentos ordenados de cada dimensión
     */
    public StatisticsDTO statistics(EventFilter filter) {
        filter.requireStatisticsWindow();
        var q = filter(filter);
        String sql = """
                SELECT grouping(action, resource_type, utc_day) AS dimension,
                       coalesce(action, resource_type, to_char(utc_day, 'YYYY-MM-DD')) AS key, count(*) AS n
                FROM (SELECT action, resource_type, (occurred_at AT TIME ZONE 'UTC')::date AS utc_day
                      FROM audit_events WHERE %s) filtered
                GROUP BY GROUPING SETS ((action), (resource_type), (utc_day), ())
                ORDER BY 1, 2
                """.formatted(q.where());
        return jdbc.query(sql, q.args(), rows -> {
            var actions = new ArrayList<StatisticsDTO.Count>();
            var types = new ArrayList<StatisticsDTO.Count>();
            var days = new ArrayList<StatisticsDTO.Count>();
            long total = 0;
            while (rows.next()) {
                var group = new StatisticsDTO.Count(rows.getString("key"), rows.getLong("n"));
                // GROUPING activa el bit de cada expresión ausente, de izquierda a derecha.
                switch (rows.getInt("dimension")) {
                case 0b011 -> actions.add(group);
                case 0b101 -> types.add(group);
                case 0b110 -> days.add(group);
                case 0b111 -> total = group.count();
                default -> throw new IllegalStateException("Agrupación de auditoría desconocida.");
                }
            }
            return new StatisticsDTO(filter.fromDate(), filter.toDate(), total, actions, types, days);
        });
    }

    /**
     * Selecciona los hechos comunicables del reporte y, si procede, del expediente asociado. Se excluye el cambio
     * inicial que ya explica la derivación. El orden ascendente de instante y UUID usa un ancla exclusiva. Los hechos
     * se deben proyectar antes de responder por HTTP.
     *
     * @param report   reporte autorizado
     * @param incident expediente actual, o null para excluir el tramo operativo
     * @param since    inicio inclusivo de la asociación, aplicable solo a hechos del expediente
     * @param window   continuación validada para esa asociación
     * @return hechos internos del tramo visible y continuación opcional
     */
    public CursorPage<EventDTO> history(UUID report, UUID incident, Instant since, CursorCodec.Window window) {
        var args = new MapSqlParameterSource("report", report).addValue("incident", incident).addValue("since",
                Timestamp.from(since));
        var q = new Query(
                """
                        (resource_type='REPORT' AND resource_id=cast(:report as text) AND report_id=:report
                            AND action IN ('REPORT_CREATED','REPORT_UPDATED','REPORT_REVIEWED','REPORT_INFORMATION_RESPONDED'))
                        OR (resource_type='INCIDENT' AND incident_id=:incident AND occurred_at>=:since
                            AND (action IN ('INCIDENT_PRIORITY_CHANGED','DEPARTMENT_REFERRED','DEPARTMENT_TRANSFERRED')
                              OR (schema_version=2 AND action='INCIDENT_STATUS_CHANGED' AND details->>'fromStatus'<>'PENDING'
                                AND details->>'toStatus' IN ('WORK_ASSIGNED','IN_PROGRESS','ASSIGNED_TO_DEPARTMENT','RESOLVED','CLOSED'))))
                        """,
                args);
        return page(q, window, true);
    }

    private CursorPage<EventDTO> page(Query query, CursorCodec.Window window, boolean ascending) {
        var args = query.args().addValue("limit", window.limit());
        String where = "(" + query.where() + ")";
        if (window.at() != null) {
            where += " AND (occurred_at,id) " + (ascending ? ">" : "<") + " (:time,:id)";
            args.addValue("time", Timestamp.from(window.at())).addValue("id", window.id());
        }
        String order = ascending ? "occurred_at, id" : "occurred_at DESC, id DESC";
        var data = jdbc.query("SELECT * FROM audit_events WHERE " + where + " ORDER BY " + order + " LIMIT :limit",
                args, this::row).stream().map(EventDTO::from).toList();
        return window.page(data, event -> event.occurredAt(), event -> event.id());
    }

    private Query filter(EventFilter f) {
        var clauses = new ArrayList<String>();
        var args = new MapSqlParameterSource();
        add(clauses, args, "occurred_at>=:from", "from", f.fromDate() == null ? null : Timestamp.from(f.lowerBound()));
        add(clauses, args, "occurred_at<=:to", "to", f.toDate() == null ? null : Timestamp.from(f.upperBound()));
        add(clauses, args, "actor_user_id=:actor", "actor", f.actorId());
        add(clauses, args, "action=:action", "action", f.action());
        add(clauses, args, "resource_type=:type", "type", f.resourceType());
        add(clauses, args, "resource_id=:resource", "resource", f.resourceId());
        add(clauses, args, "report_id=:report", "report", f.reportId());
        add(clauses, args,
                "(incident_id=:incident OR (action='REPORT_REASSOCIATED' AND details->>'originIncidentId'=cast(:incident as text)))",
                "incident", f.incidentId());
        return new Query(clauses.isEmpty() ? "TRUE" : String.join(" AND ", clauses), args);
    }

    private static void add(List<String> clauses, MapSqlParameterSource args, String sql, String key, Object value) {
        if (value != null) {
            clauses.add(sql);
            args.addValue(key, value);
        }
    }

    private StoredEvent row(ResultSet r, int index) throws SQLException {
        return new StoredEvent(new AuditMessage(r.getObject("id", UUID.class), r.getInt("schema_version"),
                r.getString("source"), r.getString("action"), r.getString("resource_type"), r.getString("resource_id"),
                r.getObject("actor_user_id", UUID.class), r.getObject("report_id", UUID.class),
                r.getObject("incident_id", UUID.class), r.getTimestamp("occurred_at").toInstant(),
                r.getString("request_id"), r.getString("summary"), mapper.readValue(r.getString("details"), DETAILS)),
                r.getTimestamp("received_at").toInstant());
    }

    private record Query(String where, MapSqlParameterSource args) {
    }
}
