package es.grupo18.urbanpulse.audit.outbox;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import es.grupo18.urbanpulse.audit.messaging.AuditMessage;
import es.grupo18.urbanpulse.audit.messaging.EventContract;

/** JDBC participa en la conexión de JpaTransactionManager: nunca confirma por separado. */
@Service
public class OutboxRecorder implements AuditRecorder {
    private static final Object CORRELATION = new Object();
    private final JdbcClient jdbc;
    private final EventContract contract;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public OutboxRecorder(JdbcClient jdbc, EventContract contract) {
        this.jdbc = jdbc; this.contract = contract;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(String action, String resource, UUID resourceId, UUID actor,
            UUID reportId, UUID incidentId, Instant occurredAt, Map<String, String> details) {
        occurredAt = occurredAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id = jdbc.sql("select uuidv7()").query(UUID.class).single();
        var event = new AuditMessage(id, 2, "urbanpulse-backend", action, resource,
                resourceId.toString(), actor, reportId, incidentId, occurredAt, correlation(), null, details);
        byte[] body = mapper.writeValueAsBytes(event);
        contract.decode(body); // Incluye el límite de bytes y las reglas por acción antes de escribir.
        jdbc.sql("""
                insert into audit_outbox(id,schema_version,payload,occurred_at) values(?,2,?,?)
                """).params(id, new String(body, java.nio.charset.StandardCharsets.UTF_8), Timestamp.from(occurredAt)).update();
        return id;
    }

    private static String correlation() {
        var existing = (String) TransactionSynchronizationManager.getResource(CORRELATION);
        if (existing != null) return existing;
        String value = UUID.randomUUID().toString();
        TransactionSynchronizationManager.bindResource(CORRELATION, value);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void suspend() { TransactionSynchronizationManager.unbindResource(CORRELATION); }
            @Override public void resume() { TransactionSynchronizationManager.bindResource(CORRELATION, value); }
            @Override public void afterCompletion(int status) { TransactionSynchronizationManager.unbindResourceIfPossible(CORRELATION); }
        });
        return value;
    }
}
