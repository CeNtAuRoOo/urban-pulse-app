package es.grupo18.urbanpulse.incidents.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import es.grupo18.urbanpulse.audit.outbox.OutboxRecorder.DomainChange;
import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO;
import es.grupo18.urbanpulse.incidents.repository.StatisticsRepository;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatisticsCacheTest {
    private final AtomicLong time = new AtomicLong();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    private final StatisticsCache cache = cache(true);
    private final OperationalFilters all = new OperationalFilters(null, null, null, null, null, null);
    private final AtomicInteger loads = new AtomicInteger();
    private final Supplier<StatisticsDTO> loader = () -> new StatisticsDTO(Instant.EPOCH, loads.incrementAndGet(),
            0, 0, 0, null, List.of(), List.of(), List.of(), List.of(), List.of());

    private StatisticsCache cache(boolean enabled) {
        return new StatisticsCache(new StatisticsCache.Settings(enabled, 2, 5), metrics, time::get);
    }

    @Test
    void hitsFiltersExpiryBypassAndFailure() {
        var empty = cache.read(0, true, all, loader);
        assertThat(cache.read(0, true, all, loader)).isSameAs(empty);
        assertThat(loads.get()).isOne();
        var filtered = new OperationalFilters(null, UUID.randomUUID(), null, null, null, null);
        assertThat(cache.read(0, true, filtered, loader).total()).isEqualTo(2);
        time.addAndGet(TimeUnit.SECONDS.toNanos(5));
        assertThatThrownBy(() -> cache.read(0, true, all, () -> {
            throw new IllegalStateException();
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cache.read(0, true, all, loader).total()).isEqualTo(3);
        assertThat(cache.read(0, false, all, loader).total()).isEqualTo(4);
        var disabled = cache(false);
        disabled.read(0, true, all, loader);
        disabled.read(0, true, all, loader);
        assertThat(loads.get()).isEqualTo(6);
    }

    @Test
    void authorizationFailureDoesNotServeOrRecomputeAWarmResult() {
        var user = UUID.randomUUID();
        var global = new IncidentVisibility.Access(user, true);
        var visibility = mock(IncidentVisibility.class);
        var repository = mock(StatisticsRepository.class);
        var service = new StatisticsService(visibility, repository, cache, metrics);
        var unavailable = new org.springframework.dao.DataAccessResourceFailureException("test");
        when(visibility.operational(user, 0)).thenReturn(global).thenThrow(unavailable).thenReturn(global);
        when(repository.calculate(global, all)).thenAnswer(call -> loader.get());

        var warm = service.read(user, 0, all);
        assertThatThrownBy(() -> service.read(user, 0, all)).isSameAs(unavailable);
        assertThat(service.read(user, 0, all)).isSameAs(warm);
        verify(repository).calculate(global, all);
        assertThat(registry.get("urbanpulse.dashboard.cache").tag("result", "hit").counter().count()).isOne();
    }

    @Test
    void capacityIsBounded() {
        for (int i = 0; i < 200; i++)
            cache.read(i, true, all, loader);
        org.awaitility.Awaitility.await().untilAsserted(() -> {
            assertThat(registry.get("urbanpulse.dashboard.cache.size").gauge().value()).isLessThanOrEqualTo(2);
            assertThat(registry.get("urbanpulse.dashboard.cache").tag("result", "eviction").counter().count())
                    .isGreaterThan(0);
        });
    }

    @Test
    void concurrentMissesCoalesceAndOldSnapshotCannotRepopulate() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> cache.read(0, true, all, () -> {
                started.countDown();
                try {
                    assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
                return loader.get();
            }));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            var waiter = pool.submit(() -> cache.read(0, true, all, loader));
            try {
                org.awaitility.Awaitility.await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                        assertThat(registry.get("urbanpulse.dashboard.cache").tag("result", "miss")
                                .counter().count()).isEqualTo(2));
                cache.invalidate(new DomainChange());
            } finally {
                release.countDown();
            }
            assertThat(waiter.get()).isSameAs(first.get());
            assertThat(cache.read(cache.generation(), true, all, loader)).isNotSameAs(first.get());
            assertThat(loads.get()).isEqualTo(2);
        }
    }
}
