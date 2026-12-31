package es.grupo18.urbanpulse.shared.validation;

import org.junit.jupiter.api.Test;

import es.grupo18.urbanpulse.shared.error.ApiException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BusinessTextTest {
    @Test
    void checksRawTextBeforeTrimAndCountsSupplementaryCharactersAfterwards() {
        for (String invalid : new String[] { null, " ", "\0abc", "ab\0c", "abc\0", "ab\uD800c", "\uDC00abc" }) {
            assertThatThrownBy(() -> BusinessText.required(invalid, 1, 10)).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.status().value()).isEqualTo(422));
        }
        for (int n : new int[] { 1, 3, 5, 10, 150, 1000, 2000, 4000, 5000 }) {
            String sample = "🚦".repeat(n);
            assertThat(BusinessText.required(" \t" + sample + "\r ", n, n)).isEqualTo(sample);
            assertThatThrownBy(() -> BusinessText.required(sample + "x", n, n)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> BusinessText.required(sample, n + 1, n + 2)).isInstanceOf(ApiException.class);
            assertThat(BusinessText.optional(sample, n)).isEqualTo(sample);
        }
        assertThat(BusinessText.optional(null, 10)).isNull();
        assertThat(BusinessText.optional(" a ", 3)).isEqualTo(" a ");
    }
}
