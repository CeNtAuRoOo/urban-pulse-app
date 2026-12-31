package es.grupo18.urbanpulse.audit;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import es.grupo18.urbanpulse.audit.outbox.OutboxPublisher;
import es.grupo18.urbanpulse.audit.outbox.OutboxStore;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Verifica los tres resultados de transporte contra RabbitMQ, sin depender de un reloj de polling. */
@Testcontainers
class AuditPublisherIT {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    @Container
    static final RabbitMQContainer BROKER = new RabbitMQContainer("rabbitmq:4.2-management");

    static {
        BROKER.withAdminUser("test_admin");
        BROKER.withAdminPassword("test_admin_password");
    }

    final OutboxStore store = mock(OutboxStore.class);
    final OutboxStore.Delivery delivery = new OutboxStore.Delivery(UUID.randomUUID(), "{\"sample\":true}", 2, 1,
            UUID.randomUUID());

    @Test
    void timeoutNeverConfirmsAnUncertainDelivery() {
        var publisher = new OutboxPublisher(store, mock(RabbitTemplate.class), Duration.ofMillis(5),
                Duration.ofSeconds(30), Duration.ofMinutes(5), 1, metrics);
        publisher.publish(delivery);
        verify(store).retry(delivery, "UNCERTAIN", Duration.ofSeconds(1));
        assertThat(registry.get("urbanpulse.operation").tag("operation", "broker_confirm")
                .tag("outcome", "uncertain").timer().count()).isOne();
        assertThat(registry.find("urbanpulse.operation").tag("outcome", "ack").timer()).isNull();
        verify(store, never()).published(any());
    }

    @Test
    void mandatoryReturnAndNackStayRecoverableAndOnlyRoutedAckConfirms() throws Exception {
        var factory = new CachingConnectionFactory(BROKER.getHost(), BROKER.getAmqpPort());
        factory.setUsername("test_admin");
        factory.setPassword("test_admin_password");
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        var rabbit = new RabbitTemplate(factory);
        // Las transiciones solo cuentan si la base acepta el cambio de la reserva vigente.
        when(store.retry(delivery, "UNROUTABLE", Duration.ofSeconds(1))).thenReturn(true);
        when(store.retry(delivery, "NACK", Duration.ofSeconds(1))).thenReturn(true);
        when(store.published(delivery)).thenReturn(true);
        var publisher = new OutboxPublisher(store, rabbit, Duration.ofSeconds(5), Duration.ofSeconds(30),
                Duration.ofMinutes(5), 1, metrics);
        try (var connection = factory.createConnection(); var channel = connection.createChannel(false)) {
            channel.exchangeDeclare("urbanpulse.audit", "direct", true);
            publisher.publish(delivery);
            verify(store).retry(delivery, "UNROUTABLE", Duration.ofSeconds(1));
            channel.queueDeclare("full", true, false, false, Map.of("x-max-length", 0, "x-overflow", "reject-publish"));
            channel.queueBind("full", "urbanpulse.audit", "audit.v2");
            publisher.publish(delivery);
            verify(store).retry(delivery, "NACK", Duration.ofSeconds(1));
            verify(store, never()).published(any());
            channel.queueUnbind("full", "urbanpulse.audit", "audit.v2");
            channel.queueDeclare("events", true, false, false, Map.of("x-queue-type", "quorum"));
            channel.queueBind("events", "urbanpulse.audit", "audit.v2");
            publisher.publish(delivery);
            verify(store).published(delivery);
            for (String outcome : new String[] { "unroutable", "nack", "ack" }) {
                assertThat(registry.get("urbanpulse.operation").tag("operation", "broker_confirm")
                        .tag("outcome", outcome).timer().count()).isOne();
            }
            assertThat(registry.get("urbanpulse.outbox.transitions").tag("outcome", "retry").counter().count())
                    .isEqualTo(2);
            assertThat(registry.get("urbanpulse.outbox.transitions").tag("outcome", "published").counter().count())
                    .isOne();
            var message = rabbit.receive("events", 5000);
            assertThat(message).isNotNull();
            assertThat(message.getMessageProperties().getReceivedDeliveryMode())
                    .isEqualTo(MessageDeliveryMode.PERSISTENT);
            assertThat(message.getMessageProperties().getMessageId()).isEqualTo(delivery.id().toString());
            assertThat(message.getBody()).isEqualTo(delivery.payload().getBytes(StandardCharsets.UTF_8));
        } finally {
            factory.destroy();
        }
    }
}
