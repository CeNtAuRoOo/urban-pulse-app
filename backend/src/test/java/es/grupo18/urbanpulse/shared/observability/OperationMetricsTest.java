package es.grupo18.urbanpulse.shared.observability;

import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import io.micrometer.core.instrument.MeterRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class OperationMetricsTest {
    @Test
    void brokenRegistryNeverReplaysTheActionOrMasksItsResult(CapturedOutput output) {
        var registry = mock(MeterRegistry.class);
        var failure = new IllegalStateException("private diagnostic detail");
        when(registry.timer("urbanpulse.operation", "operation", "test", "outcome", "success")).thenThrow(failure);
        when(registry.timer("urbanpulse.operation", "operation", "test", "outcome", "failure")).thenThrow(failure);
        when(registry.counter("urbanpulse.test", "outcome", "retry")).thenThrow(failure);
        var metrics = new OperationMetrics(registry);
        var calls = new AtomicInteger();

        assertThat(metrics.measure("test", calls::incrementAndGet)).isOne();
        var original = new IllegalArgumentException("business error");
        assertThatThrownBy(() -> metrics.measure("test", () -> {
            calls.incrementAndGet();
            throw original;
        })).isSameAs(original);
        metrics.increment("urbanpulse.test", "outcome", "retry");

        assertThat(calls.get()).isEqualTo(2);
        assertThat(output.getAll()).contains("METRICS_UNAVAILABLE", "IllegalStateException")
                .doesNotContain("private diagnostic detail", "business error");
    }
}
