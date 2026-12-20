package es.grupo18.urbanpulse.audit;

import java.time.Duration;
import java.util.UUID;

import es.grupo18.urbanpulse.audit.outbox.OutboxPublisher;
import es.grupo18.urbanpulse.audit.outbox.OutboxStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class OutboxPublisherTest {
    private final OutboxStore store = mock(OutboxStore.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxStore.Delivery delivery = new OutboxStore.Delivery(UUID.randomUUID(), "opaque-body", 2, 1,
            UUID.randomUUID());
    private final OutboxPublisher publisher = new OutboxPublisher(store, rabbit, Duration.ofSeconds(1),
            Duration.ofSeconds(30), Duration.ofMinutes(5), 1);

    private void confirm(boolean ack) {
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).send(eq("urbanpulse.audit"), eq("audit.v2"), any(Message.class), any(CorrelationData.class));
    }

    @Test
    void localFailureAfterAckDoesNotInventATransportError(CapturedOutput log) {
        confirm(true);
        var failure = new DataAccessResourceFailureException("private SQL error");
        when(store.published(delivery)).thenThrow(failure);
        assertThatThrownBy(() -> publisher.publish(delivery)).isSameAs(failure);
        verify(store, never()).retry(any(), any(), any());
        assertThat(log.getAll()).contains("AUDIT_LOCAL_FAILURE", "phase=AFTER_ACK", delivery.id().toString())
                .doesNotContain("TRANSPORT", "private SQL error", delivery.payload());
    }

    @Test
    void staleTokenIsVisibleBothOnAckAndOnRetry(CapturedOutput log) {
        confirm(true);
        publisher.publish(delivery);
        confirm(false);
        publisher.publish(delivery);
        verify(store).published(delivery);
        verify(store).retry(delivery, "NACK", Duration.ofSeconds(1));
        assertThat(log.getAll()).contains("AUDIT_LEASE_LOST", "phase=AFTER_ACK", "phase=RETRY")
                .doesNotContain("AUDIT_PUBLISH_RETRY", delivery.payload());
    }

    @Test
    void interruptedWaitPreservesTheInterruptAndDelivery() {
        try {
            Thread.currentThread().interrupt();
            publisher.publish(delivery);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(store).retry(delivery, "INTERRUPTED", Duration.ofSeconds(1));
        verify(store, never()).published(delivery);
    }
}
