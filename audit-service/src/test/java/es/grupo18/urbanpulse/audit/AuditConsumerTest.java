package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionSystemException;
import jakarta.validation.Validation;
import es.grupo18.urbanpulse.audit.messaging.*;
import es.grupo18.urbanpulse.audit.repository.EventRepository;

class AuditConsumerTest {
    private final EventContract contract = new EventContract(Validation.buildDefaultValidatorFactory().getValidator());
    private final EventRepository events = mock(EventRepository.class);
    private final AuditConsumer consumer = new AuditConsumer(contract, events, 1);
    private Message message() { return new Message(EventContractTest.VALID.getBytes(StandardCharsets.UTF_8)); }
    @Test void retriesDatabaseAndCommitFailuresThenSucceeds() {
        when(events.insert(any())).thenThrow(new DataAccessResourceFailureException("offline"))
            .thenThrow(new TransactionSystemException("commit failed")).thenReturn(true);
        consumer.receive(message()); verify(events, times(3)).insert(any());
    }
    @Test void boundsRetriesAndRejectsWithoutRequeue() {
        when(events.insert(any())).thenThrow(new DataAccessResourceFailureException("offline"));
        assertThatThrownBy(() -> consumer.receive(message())).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(events, times(4)).insert(any());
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

    @Test void invalidMessageNeverTouchesPersistence() {
        assertThatThrownBy(() -> consumer.receive(new Message("{}".getBytes(StandardCharsets.UTF_8)))).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(events);
    }
}
