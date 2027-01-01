package es.grupo18.urbanpulse.audit.outbox;

import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import es.grupo18.urbanpulse.audit.messaging.AuditMessage;
import es.grupo18.urbanpulse.audit.messaging.EventContract;

import tools.jackson.databind.json.JsonMapper;

/**
 * Escribe en la conexión de JpaTransactionManager. Cada transacción mantiene su propia correlación, que se suspende y
 * recupera con ella. Identifica el conjunto de efectos, incluso cuando varios mensajes vuelven a enviarse en intentos
 * AMQP distintos.
 */
@Slf4j
@Service
public class OutboxRecorder implements AuditRecorder {
    private static final Object CORRELATION = new Object();
    private static final int BLOCK_SIZE = 100;
    private static final String INSERT = """
            insert into audit_outbox(id,schema_version,payload,occurred_at) values(?,2,?,?)
            """;
    private final JdbcTemplate jdbc;
    private final EventContract contract;
    private final ApplicationEventPublisher events;
    private final JsonMapper mapper = JsonMapper.builder().build();

    /** Señal local sin datos del evento. Los lectores esperan al commit de la transacción municipal. */
    public record DomainChange() {
    }

    /**
     * Prepara la inserción de hechos validados en la transacción de dominio.
     *
     * @param jdbc     conexión transaccional del dominio
     * @param contract misma validación que aplica el consumidor
     * @param events señales internas de la aplicación
     */
    public OutboxRecorder(JdbcTemplate jdbc, EventContract contract, ApplicationEventPublisher events) {
        this.events = events;
        this.jdbc = jdbc;
        this.contract = contract;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(String action, String resource, UUID resourceId, UUID actor, UUID reportId, UUID incidentId,
            Instant occurredAt, Map<String, String> details) {
        UUID id = jdbc.queryForObject("select uuidv7()", UUID.class);
        var fact = new Fact(action, resource, resourceId, reportId, incidentId, details);
        if (jdbc.update(INSERT, row(id, actor, occurredAt, fact)) != 1) {
            throw new IllegalStateException("Outbox insert failed");
        }
        log.atDebug().addKeyValue("event", "AUDIT_STAGED").addKeyValue("eventId", id).addKeyValue("action", action)
                .addKeyValue("reportId", reportId).addKeyValue("incidentId", incidentId)
                .log("Hecho preparado en la transacción municipal");
        return id;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAll(UUID actor, Instant occurredAt, List<Fact> facts) {
        for (int first = 0; first < facts.size(); first += BLOCK_SIZE) {
            int size = Math.min(BLOCK_SIZE, facts.size() - first);
            var ids = jdbc.queryForList("select uuidv7() from generate_series(1, ?)", UUID.class, size);
            var batch = new ArrayList<Object[]>(size);
            for (int n = 0; n < size; n++) {
                batch.add(row(ids.get(n), actor, occurredAt, facts.get(first + n)));
            }
            int[] written = jdbc.batchUpdate(INSERT, batch);
            if (written.length != size || java.util.Arrays.stream(written)
                    .anyMatch(count -> count != 1 && count != Statement.SUCCESS_NO_INFO)) {
                throw new IllegalStateException("Incomplete outbox batch");
            }
        }
    }

    private Object[] row(UUID id, UUID actor, Instant time, Fact fact) {
        Instant at = time.truncatedTo(ChronoUnit.MICROS);
        var event = new AuditMessage(id, 2, "urbanpulse-backend", fact.action(), fact.resource(),
                fact.resourceId().toString(), actor, fact.reportId(), fact.incidentId(), at, correlation(), null,
                fact.details());
        byte[] body = mapper.writeValueAsBytes(event);
        contract.decode(body);
        return new Object[] { id, new String(body, StandardCharsets.UTF_8), Timestamp.from(at) };
    }

    private String correlation() {
        var existing = (String) TransactionSynchronizationManager.getResource(CORRELATION);
        if (existing != null)
            return existing;
        String value = UUID.randomUUID().toString();
        TransactionSynchronizationManager.bindResource(CORRELATION, value);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void suspend() {
                TransactionSynchronizationManager.unbindResource(CORRELATION);
            }

            @Override
            public void resume() {
                TransactionSynchronizationManager.bindResource(CORRELATION, value);
            }

            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(CORRELATION);
            }
        });
        events.publishEvent(new DomainChange());
        return value;
    }
}
