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

    public AuditConsumer(EventContract contract, EventRepository events,
            @Value("${audit.messaging.retry-delay-ms:1000}") long delay) {
        this.contract = contract; this.events = events;
        if (delay < 1 || delay > 10000) throw new IllegalArgumentException("Invalid retry delay");
        this.delay = delay;
    }

    @RabbitListener(id = "auditConsumer", queues = "urbanpulse.audit.v1", containerFactory = "auditListenerFactory")
    public void receive(Message message) { consume(message, 1); }

    private void consume(Message message, int version) {
        AuditMessage event;
        try { event = contract.decode(message.getBody()); }
        catch (InvalidEventException ex) { throw quarantine("INVALID_EVENT"); }
        if (event.schemaVersion() != version) throw quarantine("WRONG_QUEUE");
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                boolean inserted = events.insert(event);
                log.info("event=AUDIT_CONSUMED id={} inserted={}", event.id(), inserted);
                return;
            } catch (InvalidEventException ex) {
                throw quarantine("EVENT_ID_CONFLICT");
            } catch (DataAccessException | TransactionException ex) {
                log.warn("event=AUDIT_PERSISTENCE_RETRY id={} attempt={} exceptionType={}", event.id(), attempt + 1, ex.getClass().getSimpleName());
                if (attempt == 3) throw quarantine("PERSISTENCE_RETRIES_EXHAUSTED");
                try { Thread.sleep(delay * (1L << attempt)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw quarantine("CONSUMPTION_INTERRUPTED");
                }
            }
        }
    }
    private AmqpRejectAndDontRequeueException quarantine(String code) {
        log.error("event=AUDIT_QUARANTINED reason={}", code);
        return new AmqpRejectAndDontRequeueException(code);
    }

    @RabbitListener(id = "auditConsumerV2", queues = "urbanpulse.audit.v2", containerFactory = "auditListenerFactory")
    public void receiveV2(Message message) { consume(message, 2); }
}
