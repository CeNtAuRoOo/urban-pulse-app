package es.grupo18.urbanpulse.audit.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Entrega al menos una vez: una confirmación incierta conserva el mismo UUID y payload. */
@Component
@ConditionalOnProperty(name = "audit.publisher.enabled", havingValue = "true")
public class OutboxPublisher {
    private final OutboxStore store;
    private final RabbitTemplate rabbit;
    private final Duration timeout;
    private final Duration lease;
    private final Duration maxDelay;
    private final int batch;

    public OutboxPublisher(OutboxStore store, RabbitTemplate rabbit,
            @Value("${audit.publisher.confirm-timeout:5s}") Duration timeout,
            @Value("${audit.publisher.lease:30s}") Duration lease,
            @Value("${audit.publisher.max-delay:5m}") Duration maxDelay,
            @Value("${audit.publisher.batch-size:20}") int batch) {
        if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(30)) > 0
                || lease.compareTo(timeout.plusSeconds(10)) < 0 || lease.compareTo(Duration.ofMinutes(10)) > 0
                || maxDelay.compareTo(Duration.ofSeconds(1)) < 0 || maxDelay.compareTo(Duration.ofHours(1)) > 0
                || batch < 1 || batch > 100) throw new IllegalArgumentException("Invalid outbox limits");
        this.store=store; this.rabbit=rabbit; this.timeout=timeout; this.lease=lease; this.maxDelay=maxDelay; this.batch=batch;
        rabbit.setMandatory(true);
        // Nunca imprimir ReturnedMessage, que contiene el cuerpo.
        rabbit.setReturnsCallback(returned -> { });
    }

    @Scheduled(fixedDelayString = "${audit.publisher.poll-delay:2000}")
    public void poll() {
        try {
            for (int i=0; i<batch && !Thread.currentThread().isInterrupted(); i++) {
                var delivery=store.claim(lease); // Una reserva por envío, no caduca esperando al resto del lote.
                if (delivery.isEmpty()) return;
                publish(delivery.get());
            }
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("event=AUDIT_PUBLISHER_UNAVAILABLE type={}", ex.getClass().getSimpleName());
        }
    }

    public void publish(OutboxStore.Delivery delivery) {
        String failure;
        try {
            var properties = new MessageProperties();
            properties.setContentType("application/json");
            properties.setContentEncoding("UTF-8");
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            properties.setMessageId(delivery.id().toString());
            // Una correlación AMQP por intento, distinta del requestId funcional del payload.
            var correlation = new CorrelationData(delivery.lease().toString());
            rabbit.send("urbanpulse.audit", "audit.v" + delivery.version(),
                    new Message(delivery.payload().getBytes(StandardCharsets.UTF_8),properties),correlation);
            var confirm=correlation.getFuture().get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            if (correlation.getReturned()!=null) failure="UNROUTABLE";
            else if (!confirm.ack()) failure="NACK";
            else {
                store.published(delivery); // Si cae aquí, la reserva caduca y se repite el original.
                return;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt(); failure="INTERRUPTED";
        } catch (TimeoutException | java.util.concurrent.ExecutionException ex) {
            failure="UNCERTAIN";
        } catch (RuntimeException ex) {
            failure="TRANSPORT";
        }
        store.retry(delivery,failure,Duration.ofMillis(Math.min(maxDelay.toMillis(),
                1000L << (int)Math.min(20,Math.max(0,delivery.attempts()-1)))));
        LoggerFactory.getLogger(getClass()).warn("event=AUDIT_PUBLISH_RETRY id={} code={} attempt={}",
                delivery.id(),failure,delivery.attempts());
    }

    @Scheduled(fixedDelayString = "${audit.publisher.metrics-delay:60000}")
    public void metrics() {
        try {
            var m=store.metrics();
            LoggerFactory.getLogger(getClass()).info("event=AUDIT_OUTBOX pending={} oldestSeconds={} confirmed={} retries={} failed={}",
                    m.pending(),m.oldestSeconds(),m.confirmed(),m.retries(),m.failed());
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("event=AUDIT_OUTBOX_METRICS_UNAVAILABLE");
        }
    }
}
