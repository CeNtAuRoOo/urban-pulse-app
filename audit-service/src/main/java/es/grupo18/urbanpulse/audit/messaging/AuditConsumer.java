package es.grupo18.urbanpulse.audit.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import es.grupo18.urbanpulse.audit.repository.EventRepository;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/** Cuatro intentos locales acotados. AUTO ack solo se produce después de retornar del commit. */
@Component
public class AuditConsumer {
    private static final Logger log = LoggerFactory.getLogger(AuditConsumer.class);
    private final EventContract contract;
    private final EventRepository events;
    private final long delay;
    private final OperationMetrics metrics;

    /**
     * Limita los reintentos a incidencias de persistencia usando pausas de duración creciente.
     *
     * @param contract validador cerrado de los cuerpos v1 y v2
     * @param events escritura en una transacción por intento
     * @param delay pausa inicial en milisegundos para los tres reintentos de persistencia
     * @param metrics tiempos de persistencia y resultados del consumidor
     */
    public AuditConsumer(EventContract contract, EventRepository events,
            @Value("${audit.messaging.retry-delay-ms:1000}") long delay, OperationMetrics metrics) {
        this.metrics = metrics;
        this.contract = contract; this.events = events;
        if (delay < 1 || delay > 10000) throw new IllegalArgumentException("Invalid retry delay");
        this.delay = delay;
    }

    /**
     * Consume una entrega histórica. El contenedor confirma al retorno tras persistir o comprobar la repetición.
     * @param message bytes de la cola v1
     */
    @RabbitListener(id = "auditConsumer", queues = "urbanpulse.audit.v1", containerFactory = "auditListenerFactory")
    public void receive(Message message) { consume(message, 1); }

    /**
     * Rechaza sin reintentar un cuerpo inválido, una versión de otra cola o una colisión de UUID.
     * Ante error de persistencia realiza hasta cuatro intentos con pausas de una, dos y cuatro
     * veces la demora inicial. Una interrupción restaura el indicador del hilo. Tanto el agotamiento
     * como la interrupción envían el mensaje a cuarentena. Solo se vuelve con normalidad tras
     * confirmación SQL de una inserción o una repetición idéntica, antes del ACK automático.
     *
     * @param message mensaje original sin reinterpretar sus bytes
     * @param version versión asignada a la cola
     * @throws AmqpRejectAndDontRequeueException si debe aplicarse el destino de cuarentena
     */
    private void consume(Message message, int version) {
        AuditMessage event;
        try { event = contract.decode(message.getBody()); }
        catch (InvalidEventException ex) { throw quarantine("INVALID_EVENT", message, null); }
        if (event.schemaVersion() != version) throw quarantine("WRONG_QUEUE", message, event);
        for (int attempt = 0; attempt < 4; attempt++) {
            if (attempt > 0) metrics.increment("urbanpulse.audit.retries");
            try {
                boolean inserted = persist(event);
                var entry = inserted ? log.atDebug() : log.atInfo();
                entry.addKeyValue("event", "AUDIT_CONSUMED").addKeyValue("eventId", event.id())
                        .addKeyValue("incidentId", event.incidentId()).addKeyValue("reportId", event.reportId())
                        .addKeyValue("inserted", inserted).addKeyValue("attempt", attempt + 1)
                        .log("Entrega procesada");
                return;
            } catch (InvalidEventException ex) {
                throw quarantine("EVENT_ID_CONFLICT", message, event);
            } catch (DataAccessException | TransactionException ex) {
                if (attempt == 3) throw quarantine("PERSISTENCE_RETRIES_EXHAUSTED", message, event);
                log.atWarn().addKeyValue("event", "AUDIT_PERSISTENCE_RETRY").addKeyValue("eventId", event.id())
                        .addKeyValue("attempt", attempt + 1).addKeyValue("exceptionType", ex.getClass().getSimpleName())
                        .log("Se reintentará la persistencia");
                try { Thread.sleep(delay * (1L << attempt)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw quarantine("CONSUMPTION_INTERRUPTED", message, event);
                }
            }
        }
    }

    private boolean persist(AuditMessage event) {
        long start = System.nanoTime();
        String outcome = "failure";
        try {
            boolean inserted = events.insert(event);
            outcome = inserted ? "inserted" : "duplicate";
            return inserted;
        } finally {
            metrics.duration("audit_persist", outcome, start);
        }
    }

    private AmqpRejectAndDontRequeueException quarantine(String code, Message message, AuditMessage event) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(message.getBody());
            metrics.increment("urbanpulse.audit.quarantined", "reason", code);
            log.atError().addKeyValue("event", "AUDIT_QUARANTINED").addKeyValue("reason", code)
                    .addKeyValue("eventId", event == null ? null : event.id())
                    .addKeyValue("version", event == null ? null : event.schemaVersion())
                    .addKeyValue("sha256", java.util.HexFormat.of().formatHex(digest))
                    .log("Entrega rechazada sin reencolar");
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        return new AmqpRejectAndDontRequeueException(code);
    }

    /**
     * Consume una entrega v2. Los errores permanentes y la interrupción van a cuarentena sin reencolar en origen.
     * @param message bytes originales del productor
     */
    @RabbitListener(id = "auditConsumerV2", queues = "urbanpulse.audit.v2", containerFactory = "auditListenerFactory")
    public void receiveV2(Message message) { consume(message, 2); }
}
