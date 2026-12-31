package es.grupo18.urbanpulse;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import org.jspecify.annotations.NonNull;

import es.grupo18.urbanpulse.audit.outbox.OutboxStore;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** La limpieza y la observación continúan aunque el transporte esté desactivado o espere al broker. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Slf4j
class SchedulingConfig {
    private final OutboxStore outbox;
    private final boolean enabled;
    private final AtomicReference<OutboxStore.Metrics> backlog = new AtomicReference<>();

    SchedulingConfig(OutboxStore outbox, @Value("${audit.publisher.enabled}") boolean enabled, MeterRegistry registry) {
        this.outbox = outbox;
        this.enabled = enabled;
        Gauge.builder("urbanpulse.outbox.enabled", this, config -> config.enabled ? 1 : 0).register(registry);
        gauge(registry, "pending", (OutboxStore.@NonNull Metrics m) -> m.pending());
        gauge(registry, "failed", (OutboxStore.@NonNull Metrics m) -> m.failed());
        gauge(registry, "oldest.seconds", (OutboxStore.@NonNull Metrics m) -> m.oldestSeconds());
        // El primer reintento debe tener una muestra previa de cero para medir su incremento.
        if (enabled) {
            for (String outcome : List.of("published", "recovered", "retry", "lease_lost", "local_failure")) {
                registry.counter("urbanpulse.outbox.transitions", "outcome", outcome);
            }
            for (String outcome : List.of("ack", "unroutable", "nack", "interrupted", "uncertain", "transport")) {
                registry.timer("urbanpulse.operation", "operation", "broker_confirm", "outcome", outcome);
            }
        }
        log.atInfo().addKeyValue("event", "AUDIT_PUBLISHER").addKeyValue("enabled", enabled)
                .log("Configuración del publicador");
    }

    private void gauge(MeterRegistry registry, String name, ToDoubleFunction<OutboxStore.Metrics> value) {
        Gauge.builder("urbanpulse.outbox." + name, backlog, state -> {
            var sample = state.get();
            return sample == null ? Double.NaN : value.applyAsDouble(sample);
        }).register(registry);
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.threadNamePrefix("maintenance-").build();
    }

    @Bean
    @ConditionalOnProperty(name = "audit.publisher.enabled", havingValue = "true")
    ThreadPoolTaskScheduler publisherScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(1).threadNamePrefix("publisher-").build();
    }

    @Scheduled(fixedDelayString = "${audit.publisher.metrics-delay:60000}")
    void reportBacklog() {
        try {
            var sample = outbox.metrics();
            var previous = backlog.getAndSet(sample);
            boolean changed = previous == null || (sample.pending() == 0) != (previous.pending() == 0)
                    || (sample.failed() == 0) != (previous.failed() == 0);
            var entry = changed ? log.atInfo() : log.atDebug();
            entry.addKeyValue("event", "AUDIT_OUTBOX").addKeyValue("enabled", enabled)
                    .addKeyValue("pending", sample.pending()).addKeyValue("oldestSeconds", sample.oldestSeconds())
                    .addKeyValue("failed", sample.failed()).log("Estado de la Outbox");
        } catch (RuntimeException ex) {
            backlog.set(null);
            log.atWarn().addKeyValue("event", "AUDIT_OUTBOX_METRICS_UNAVAILABLE")
                    .addKeyValue("exceptionType", ex.getClass().getSimpleName()).log("Estado de Outbox desconocido");
        }
    }
}
