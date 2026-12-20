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

/** Cuatro intentos locales acotados. AUTO ack solo se produce después de retornar del commit. */
@Component
public class AuditConsumer {
    private static final Logger log = LoggerFactory.getLogger(AuditConsumer.class);
    private final EventContract contract;
    private final EventRepository events;
    private final long delay;

    /**
     * Limita los reintentos a incidencias de persistencia usando pausas de duración creciente.
     *
     * @param contract validador cerrado de los cuerpos v1 y v2
     * @param events escritura en una transacción por intento
     * @param delay pausa inicial en milisegundos para los tres reintentos de persistencia
     */
    public AuditConsumer(EventContract contract, EventRepository events,
            @Value("${audit.messaging.retry-delay-ms:1000}") long delay) {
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
            try {
                boolean inserted = events.insert(event);
                log.info("event=AUDIT_CONSUMED id={} inserted={}", event.id(), inserted);
                return;
            } catch (InvalidEventException ex) {
                throw quarantine("EVENT_ID_CONFLICT", message, event);
            } catch (DataAccessException | TransactionException ex) {
                log.warn("event=AUDIT_PERSISTENCE_RETRY id={} attempt={} exceptionType={}", event.id(), attempt + 1, ex.getClass().getSimpleName());
                if (attempt == 3) throw quarantine("PERSISTENCE_RETRIES_EXHAUSTED", message, event);
                try { Thread.sleep(delay * (1L << attempt)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw quarantine("CONSUMPTION_INTERRUPTED", message, event);
                }
            }
        }
    }
    private AmqpRejectAndDontRequeueException quarantine(String code, Message message, AuditMessage event) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(message.getBody());
            log.error("event=AUDIT_QUARANTINED reason={} id={} version={} sha256={}", code,
                    event == null ? null : event.id(), event == null ? null : event.schemaVersion(),
                    java.util.HexFormat.of().formatHex(digest));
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
