package es.grupo18.urbanpulse.shared.error;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UniqueViolationTest {
    @Test
    void causeCyclesStopWithoutClassifyingByMessage() {
        var first = new RuntimeException("23505 functional_key");
        var second = new RuntimeException("functional_key", first);
        first.initCause(second);
        assertThat(UniqueViolation.matches(first, "functional_key")).isFalse();
    }
}
