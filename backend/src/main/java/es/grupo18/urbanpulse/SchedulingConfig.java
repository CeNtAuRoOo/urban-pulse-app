package es.grupo18.urbanpulse;

import es.grupo18.urbanpulse.audit.outbox.OutboxStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** La limpieza y la observación continúan aunque el transporte esté desactivado o espere al broker. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Slf4j
class SchedulingConfig {
    private final OutboxStore outbox;
    private final boolean enabled;

    SchedulingConfig(OutboxStore outbox, @Value("${audit.publisher.enabled}") boolean enabled) {
        this.outbox = outbox;
        this.enabled = enabled;
        log.info("event=AUDIT_PUBLISHER enabled={}", enabled);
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
            log.info("event=AUDIT_OUTBOX enabled={} pending={} oldestSeconds={} failed={}",
                    enabled, sample.pending(), sample.oldestSeconds(), sample.failed());
        } catch (RuntimeException ex) {
            log.warn("event=AUDIT_OUTBOX_METRICS_UNAVAILABLE type={}", ex.getClass().getSimpleName());
        }
    }
}
