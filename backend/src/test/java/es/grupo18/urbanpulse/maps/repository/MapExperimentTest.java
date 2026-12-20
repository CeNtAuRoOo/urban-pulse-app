package es.grupo18.urbanpulse.maps.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

class MapExperimentTest {
    @Test
    void detectsAnInjectedTailRegressionOnTheSameSamples() {
        var regular = LongStream.rangeClosed(1, 100).toArray();
        var baseline = MapExperiment.Series.of(regular);
        assertThat(baseline.p95()).isEqualTo(95);
        assertThat(baseline.p99()).isEqualTo(99);
        assertThat(MapExperiment.Series.of(regular.clone()).slowerThan(baseline)).isFalse();
        var degraded = regular.clone();
        degraded[0] = 500;
        degraded[1] = 500;
        var tail = MapExperiment.Series.of(degraded);
        assertThat(tail.p99()).isEqualTo(500);
        assertThat(tail.slowerThan(baseline)).isTrue();
    }
}
