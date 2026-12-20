package es.grupo18.urbanpulse.shared.pagination;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CursorCodecTest {
    private static final UUID SUBJECT = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-03-01T12:23:34.123456Z");
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String ORDER = "history/occurredAt:asc,id:asc";
    private final CursorCodec codec = codec(NOW, KEY);

    private record Row(Instant at, UUID id) {
    }

    private final Row anchor = new Row(NOW, UUID.randomUUID());
    private final List<Row> rows = List.of(anchor, new Row(NOW, UUID.randomUUID()));

    private static CursorCodec codec(Instant at, String secret) {
        return new CursorCodec(secret, Clock.fixed(at, ZoneOffset.UTC), JsonMapper.builder().build(),
                () -> new IllegalStateException("invalid"));
    }

    @Test
    void continuationBindsEveryArgumentAndOnlyKeepsTheLastDeliveredKey() {
        var query = codec.open(null, 1, ORDER, SUBJECT, 7, null, "A,B");
        assertThat(query.limit()).isEqualTo(2);
        assertThat(query.at()).isNull();
        assertThat(query.id()).isNull();
        var result = query.page(rows, row -> row.at(), row -> row.id());
        assertThat(result.data()).containsExactly(anchor);
        String token = result.pagination().nextCursor();
        assertThat(token).startsWith("1.").doesNotContain("A,B", SUBJECT.toString(), anchor.id().toString())
                .isNotEqualTo(query.page(rows, row -> row.at(), row -> row.id()).pagination().nextCursor());
        var next = codec(NOW.plusSeconds(899), KEY).open(token, 1, ORDER, SUBJECT, 7, null, "A,B");
        assertThat(next.at()).isEqualTo(NOW);
        assertThat(next.id()).isEqualTo(anchor.id());
        assertThat(next.page(List.of(rows.getLast()), row -> row.at(), row -> row.id()).pagination().nextCursor())
                .isNull();
        assertThat(next.page(List.<Row>of(), row -> row.at(), row -> row.id()).pagination().nextCursor()).isNull();

        for (String invalid : List.of("", " ", "2." + token.substring(2), token + "=", token.substring(0, 20),
                "1." + (token.charAt(2) == 'A' ? "B" : "A") + token.substring(3), "x".repeat(385))) {
            reject(() -> codec.open(invalid, 1, ORDER, SUBJECT, 7, null, "A,B"));
        }
        reject(() -> codec(NOW.plusSeconds(900), KEY).open(token, 1, ORDER, SUBJECT, 7, null, "A,B"));
        reject(() -> codec(NOW, "B" + KEY.substring(1)).open(token, 1, ORDER, SUBJECT, 7, null, "A,B"));
        reject(() -> codec.open(token, 1, ORDER, UUID.randomUUID(), 7, null, "A,B"));
        reject(() -> codec.open(token, 1, "other", SUBJECT, 7, null, "A,B"));
        reject(() -> codec.open(token, 1, ORDER, SUBJECT, 7, null, "A", "B"));
        reject(() -> codec.open(token, 1, ORDER, SUBJECT, 8, null, "A,B"));
        reject(() -> codec.open(token, 2, ORDER, SUBJECT, 7, null, "A,B"));
        reject(() -> codec.open(null, 0, ORDER, SUBJECT));
        reject(() -> codec.open(null, 101, ORDER, SUBJECT));
    }

    @Test
    void catalogUsesOnlyNumericAnchorAndItsOwnCeiling() {
        assertThat(codec.catalog(null, 500, SUBJECT, null).limit()).isEqualTo(501);
        var page = codec.catalog(null, 1, SUBJECT, "PARK").catalogPage(List.of(15L, 23L), value -> value);
        String token = page.pagination().nextCursor();
        assertThat(codec.catalog(token, 1, SUBJECT, "PARK").number()).isEqualTo(15L);
        reject(() -> codec.catalog(token, 1, SUBJECT, null));
        reject(() -> codec.catalog(null, 501, SUBJECT, null));
        reject(() -> codec.open(token, 1, ORDER, SUBJECT));
    }

    @Test
    void rejectsMalformedOrShortKeysWithoutEchoingTheInput() {
        for (String key : List.of("not-a-secret", "QUJD", KEY + "AAA")) {
            assertThatThrownBy(() -> codec(NOW, key)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining(key);
        }
    }

    private static void reject(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(IllegalStateException.class).hasMessage("invalid");
    }
}
