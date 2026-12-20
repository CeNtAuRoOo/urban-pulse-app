package es.grupo18.urbanpulse;

import es.grupo18.urbanpulse.audit.outbox.OutboxStore;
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
        var scheduling = new SchedulingConfig(store, false);
        scheduling.reportBacklog();
        scheduling.reportBacklog();
        assertThat(output.getAll()).contains("AUDIT_PUBLISHER enabled=false",
                "AUDIT_OUTBOX enabled=false pending=2 oldestSeconds=70.0 failed=1", "AUDIT_OUTBOX_METRICS_UNAVAILABLE")
                .doesNotContain("pending=0", "sensitive SQL");
    }
}
