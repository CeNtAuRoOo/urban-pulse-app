package es.grupo18.urbanpulse.audit.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import lombok.extern.slf4j.Slf4j;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/** Entrega al menos una vez: una confirmación incierta conserva el mismo UUID y payload. */
@Slf4j
@Component
@ConditionalOnProperty(name = "audit.publisher.enabled", havingValue = "true")
public class OutboxPublisher {
    private final OutboxStore store;
    private final RabbitTemplate rabbit;
    private final Duration timeout;
    private final Duration lease;
    private final Duration maxDelay;
    private final int batch;
    private final OperationMetrics metrics;
    // Solo lo usa el sondeo secuencial. No interviene en la reserva ni en la política de reintentos.
    private boolean claimUnavailable;

    /**
     * Activa el enrutamiento obligatorio y valida los márgenes de las reservas. La espera del ACK empieza después de
     * enviar y solo cubre la confirmación.
     *
     * @param store    reservas y confirmaciones locales en transacciones cortas
     * @param rabbit   transporte con confirmación correlacionada y devoluciones obligatorias
     * @param timeout  espera de confirmación entre 1 ms y 30 s
     * @param lease    reserva de al menos la espera más 10 s y a lo sumo 10 minutos
     * @param maxDelay límite entre 1 s y 1 hora para la demora entre intentos
     * @param batch    máximo de 1 a 100 envíos secuenciales por sondeo
     * @param metrics  tiempos del transporte y resultado de la reserva
     * @throws IllegalArgumentException si algún límite queda fuera de rango
     */
    public OutboxPublisher(OutboxStore store, RabbitTemplate rabbit,
            @Value("${audit.publisher.confirm-timeout:5s}") Duration timeout,
            @Value("${audit.publisher.lease:30s}") Duration lease,
            @Value("${audit.publisher.max-delay:5m}") Duration maxDelay,
            @Value("${audit.publisher.batch-size}") int batch, OperationMetrics metrics) {
        if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(30)) > 0
                || lease.compareTo(timeout.plusSeconds(10)) < 0 || lease.compareTo(Duration.ofMinutes(10)) > 0
                || maxDelay.compareTo(Duration.ofSeconds(1)) < 0 || maxDelay.compareTo(Duration.ofHours(1)) > 0
                || batch < 1 || batch > 100)
            throw new IllegalArgumentException("Invalid outbox limits");
        this.metrics = metrics;
        this.store = store;
        this.rabbit = rabbit;
        this.timeout = timeout;
        this.lease = lease;
        this.maxDelay = maxDelay;
        this.batch = batch;
        rabbit.setMandatory(true);
        // Nunca imprimir ReturnedMessage, que contiene el cuerpo.
        rabbit.setReturnsCallback(returned -> {
        });
    }

    /** Un sondeo por instancia. El siguiente se programa después de terminar este, incluso tras un fallo. */
    @Scheduled(scheduler = "publisherScheduler", fixedDelayString = "${audit.publisher.poll-delay}")
    public void poll() {
        for (int i = 0; i < batch && !Thread.currentThread().isInterrupted(); i++) {
            Optional<OutboxStore.Delivery> delivery;
            try {
                // Una reserva por envío, no caduca esperando al resto del lote.
                delivery = store.claim(lease);
            } catch (RuntimeException ex) {
                if (!claimUnavailable) {
                    claimUnavailable = true;
                    log.atWarn().addKeyValue("event", "AUDIT_PUBLISHER_UNAVAILABLE")
                            .addKeyValue("exceptionType", ex.getClass().getSimpleName()).log("Sondeo interrumpido");
                }
                return;
            }
            if (claimUnavailable) {
                claimUnavailable = false;
                log.atInfo().addKeyValue("event", "AUDIT_PUBLISHER_RECOVERED").log("Sondeo restablecido");
            }
            if (delivery.isEmpty())
                return;
            try {
                publish(delivery.get());
            } catch (RuntimeException alreadyReported) {
                // AUDIT_LOCAL_FAILURE ya identifica el hecho y la fase. Detener este lote como antes.
                return;
            }
        }
    }

    /**
     * Intenta publicar sin transacción de base de datos. Un fallo local posterior al ACK deja que venza la reserva si
     * el cambio no llegó a confirmarse. Un token sustituido nunca modifica la reserva nueva.
     *
     * @param delivery entrega ya reservada
     */
    public void publish(OutboxStore.Delivery delivery) {
        long start = System.nanoTime();
        String failure = send(delivery);
        metrics.duration("broker_confirm", failure == null ? "ack" : failure.toLowerCase(Locale.ROOT), start);
        String phase = failure == null ? "AFTER_ACK" : "RETRY";
        boolean recorded;
        try {
            recorded = failure == null ? store.published(delivery)
                    : store.retry(delivery, failure, Duration.ofMillis(Math.min(maxDelay.toMillis(),
                            1000L << (int) Math.min(20, Math.max(0, delivery.attempts() - 1)))));
        } catch (RuntimeException ex) {
            metrics.increment("urbanpulse.outbox.transitions", "outcome", "local_failure");
            log.atWarn().addKeyValue("event", "AUDIT_LOCAL_FAILURE").addKeyValue("eventId", delivery.id())
                    .addKeyValue("phase", phase).addKeyValue("attempt", delivery.attempts())
                    .addKeyValue("exceptionType", ex.getClass().getSimpleName())
                    .log("No se pudo confirmar el cambio local");
            throw ex;
        }
        boolean retry = delivery.attempts() > 1;
        String outcome = !recorded ? "lease_lost" : failure != null ? "retry" : retry ? "recovered" : "published";
        metrics.increment("urbanpulse.outbox.transitions", "outcome", outcome);
        if (!recorded) {
            log.atWarn().addKeyValue("event", "AUDIT_LEASE_LOST").addKeyValue("eventId", delivery.id())
                    .addKeyValue("phase", phase).log("Reserva de Outbox sustituida");
        } else if (failure != null) {
            log.atWarn().addKeyValue("event", "AUDIT_PUBLISH_RETRY").addKeyValue("eventId", delivery.id())
                    .addKeyValue("reason", failure).addKeyValue("attempt", delivery.attempts()).log("Entrega aplazada");
        } else if (retry) {
            log.atInfo().addKeyValue("event", "AUDIT_PUBLISH_RECOVERED").addKeyValue("eventId", delivery.id())
                    .addKeyValue("attempt", delivery.attempts()).log("Publicación confirmada tras reintento");
        }
    }

    /** @return código de fallo, o null solo para un ACK sin devolución */
    private String send(OutboxStore.Delivery delivery) {
        try {
            var properties = new MessageProperties();
            properties.setContentType("application/json");
            properties.setContentEncoding("UTF-8");
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            properties.setMessageId(delivery.id().toString());
            // Una correlación AMQP por intento, distinta del requestId funcional del payload.
            var correlation = new CorrelationData(delivery.lease().toString());
            rabbit.send("urbanpulse.audit", "audit.v" + delivery.version(),
                    new Message(delivery.payload().getBytes(StandardCharsets.UTF_8), properties), correlation);
            var confirm = correlation.getFuture().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (correlation.getReturned() != null)
                return "UNROUTABLE";
            return confirm.ack() ? null : "NACK";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "INTERRUPTED";
        } catch (TimeoutException | java.util.concurrent.ExecutionException ex) {
            return "UNCERTAIN";
        } catch (RuntimeException ex) {
            return "TRANSPORT";
        }
    }
}
