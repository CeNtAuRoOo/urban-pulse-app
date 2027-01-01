package es.grupo18.urbanpulse.incidents.service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.validation.annotation.Validated;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;

import es.grupo18.urbanpulse.audit.outbox.OutboxRecorder.DomainChange;
import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/**
 * Una clave por selección global y generación. Una carga anterior al commit puede terminar después, pero su resultado
 * queda bajo la generación antigua y caduca sin bloquear al escritor.
 */
@Component
@EnableConfigurationProperties(StatisticsCache.Settings.class)
class StatisticsCache {
    @Validated
    @ConfigurationProperties("dashboard.cache")
    record Settings(boolean enabled, @Min(1) @Max(1024) int capacity, @Min(1) @Max(120) int ttlSeconds) {
    }

    private record Key(long generation, OperationalFilters filters) {
    }

    private final AtomicLong generation = new AtomicLong();
    private final Cache<Key, StatisticsDTO> entries;
    private final OperationMetrics metrics;
    private final boolean enabled;

    @Autowired
    StatisticsCache(Settings settings, OperationMetrics metrics) {
        this(settings, metrics, Ticker.systemTicker());
    }

    StatisticsCache(Settings settings, OperationMetrics metrics, Ticker ticker) {
        this.metrics = metrics;
        enabled = settings.enabled();
        entries = Caffeine.newBuilder().maximumSize(settings.capacity()).ticker(ticker)
                .expireAfterWrite(Duration.ofSeconds(settings.ttlSeconds()))
                .evictionListener((key, value, cause) -> count("eviction")).build();
        metrics.registry().gauge("urbanpulse.dashboard.cache.size", entries,
                cache -> cache != null ? cache.estimatedSize() : Double.NaN);
    }

    long generation() {
        return generation.get();
    }

    @TransactionalEventListener
    void invalidate(DomainChange change) {
        generation.incrementAndGet();
        count("invalidation");
    }

    StatisticsDTO read(long version, boolean global, OperationalFilters filters, Supplier<StatisticsDTO> loader) {
        if (!global || !enabled) {
            count("bypass");
            return loader.get();
        }
        var key = new Key(version, filters);
        var hit = entries.getIfPresent(key);
        count(hit == null ? "miss" : "hit");
        if (hit != null)
            return hit;
        // Caffeine serializa el cálculo por clave. Nunca almacena una excepción.
        return entries.get(key, ignored -> loader.get());
    }

    private void count(String result) {
        metrics.increment("urbanpulse.dashboard.cache", "result", result);
    }
}
