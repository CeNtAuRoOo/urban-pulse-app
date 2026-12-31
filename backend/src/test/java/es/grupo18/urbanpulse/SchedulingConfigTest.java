package es.grupo18.urbanpulse;

import es.grupo18.urbanpulse.audit.outbox.OutboxStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class SchedulingConfigTest {
    @Test
    void disabledTransportAndMissingSamplesAreExplicit(CapturedOutput output) {
        var store = mock(OutboxStore.class);
        when(store.metrics()).thenReturn(new OutboxStore.Metrics(2, 70, 1))
                .thenThrow(new DataAccessResourceFailureException("sensitive SQL"));
        var registry = new SimpleMeterRegistry();
        var scheduling = new SchedulingConfig(store, false, registry);
        var pending = registry.get("urbanpulse.outbox.pending").gauge();
        assertThat(pending.value()).isNaN();
        scheduling.reportBacklog();
        assertThat(registry.get("urbanpulse.outbox.enabled").gauge().value()).isZero();
        assertThat(pending.value()).isEqualTo(2);
        assertThat(registry.get("urbanpulse.outbox.oldest.seconds").gauge().value()).isEqualTo(70);
        assertThat(registry.get("urbanpulse.outbox.failed").gauge().value()).isEqualTo(1);
        scheduling.reportBacklog();
        assertThat(pending.value()).isNaN();
        verify(store, times(2)).metrics();
        assertThat(output.getAll()).contains("AUDIT_PUBLISHER", "AUDIT_OUTBOX", "AUDIT_OUTBOX_METRICS_UNAVAILABLE")
                .doesNotContain("pending=0", "sensitive SQL");
    }
}
