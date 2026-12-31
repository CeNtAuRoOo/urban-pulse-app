package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionSystemException;
import jakarta.validation.Validation;
import es.grupo18.urbanpulse.audit.messaging.*;
import es.grupo18.urbanpulse.audit.repository.EventRepository;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

class AuditConsumerTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    private final EventContract contract = new EventContract(Validation.buildDefaultValidatorFactory().getValidator());
    private final EventRepository events = mock(EventRepository.class);
    private final AuditConsumer consumer = new AuditConsumer(contract, events, 1, metrics);
    private Message message() { return new Message(EventContractTest.VALID.getBytes(StandardCharsets.UTF_8)); }
    @Test void retriesDatabaseAndCommitFailuresThenSucceeds() {
        when(events.insert(any())).thenThrow(new DataAccessResourceFailureException("offline"))
            .thenThrow(new TransactionSystemException("commit failed")).thenReturn(true);
        consumer.receive(message()); verify(events, times(3)).insert(any());
        assertThat(registry.get("urbanpulse.audit.retries").counter().count()).isEqualTo(2);
        assertThat(registry.get("urbanpulse.operation").tag("outcome", "inserted").timer().count()).isOne();
        assertThat(registry.get("urbanpulse.operation").tag("outcome", "failure").timer().count()).isEqualTo(2);
    }
    @Test void boundsRetriesAndRejectsWithoutRequeue() {
        when(events.insert(any())).thenThrow(new DataAccessResourceFailureException("offline"));
        assertThatThrownBy(() -> consumer.receive(message())).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(events, times(4)).insert(any());
        assertThat(registry.get("urbanpulse.audit.retries").counter().count()).isEqualTo(3);
        assertThat(registry.get("urbanpulse.audit.quarantined").tag("reason", "PERSISTENCE_RETRIES_EXHAUSTED")
                .counter().count()).isOne();
    }
    @Test void quarantinesConflictWithoutRetry() {
        when(events.insert(any())).thenThrow(new InvalidEventException("EVENT_ID_CONFLICT"));
        assertThatThrownBy(() -> consumer.receive(message())).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(events).insert(any());
    }
    @Test void crossedVersionsAndUnrepresentableTextArePermanentBeforeSql() {
        var current = new Message(EventContractTest.V2.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> consumer.receive(current))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class).hasMessage("WRONG_QUEUE");
        assertThatThrownBy(() -> consumer.receiveV2(message()))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class).hasMessage("WRONG_QUEUE");
        var invalid = EventContractTest.VALID.replace("\"details\"", "\"summary\":\"A\\u0000B\",\"details\"");
        assertThatThrownBy(() -> consumer.receive(new Message(invalid.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class).hasMessage("INVALID_EVENT");
        verifyNoInteractions(events);
    }

    @Test void duplicateIsNotAnotherInsert() {
        when(events.insert(any())).thenReturn(false);
        consumer.receive(message());
        assertThat(registry.get("urbanpulse.operation").tag("outcome", "duplicate").timer().count()).isOne();
        assertThat(registry.find("urbanpulse.operation").tag("outcome", "inserted").timer()).isNull();
    }

    @Test void invalidMessageNeverTouchesPersistence() {
        assertThatThrownBy(() -> consumer.receive(new Message("{}".getBytes(StandardCharsets.UTF_8)))).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(events);
    }
}
