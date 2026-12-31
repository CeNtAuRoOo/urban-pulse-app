package es.grupo18.urbanpulse.reports.model;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Coordinates;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportTest {
    private final Instant now = Instant.parse("2026-11-05T10:00:00Z");
    private final User reporter = new User("Ciudadano", "synthetic@example.org", "x".repeat(60),
            java.time.Instant.now());
    private final Location position = new Location(new Coordinates(90.0, -180.0, null));

    @Test
    void correctionsAfterReassociationAdvanceAtDatabasePrecisionEvenWhenClockGoesBack() {
        var source = new Incident(null, position, now);
        var destination = new Incident(null, position, now);
        var report = new Report(reporter, "Bache grande", "Pavimento deteriorado", source, position, now);
        var association = now.plusNanos(1000);
        report.reassociate(destination, association);
        assertThat(report.correct("Bache corregido", report.getDescription(), position, now)).isTrue();
        var first = report.getUpdatedAt();
        assertThat(first).isAfter(association);
        assertThat(report.correct("Bache corregido", "Acerado deteriorado", position, now.minusSeconds(1))).isTrue();
        assertThat(report.getUpdatedAt()).isAfter(first);
        var last = report.getUpdatedAt();
        assertThat(report.correct(report.getTitle(), report.getDescription(), position, now)).isFalse();
        assertThat(report.getUpdatedAt()).isEqualTo(last);
        assertThat(report.getCreatedAt()).isEqualTo(now);
        assertThat(report.getAssociatedAt()).isEqualTo(association);
        assertThat(report.getIncident()).isSameAs(destination);
    }

    @Test
    void initialStateAndNoOpPreserveUnassignedValuesAndDates() {
        var report = new Report(reporter, "  Bache grande  ", "  Descripción suficiente  ",
                new Incident(null, position, now), position, now);
        assertThat(report.getTitle()).isEqualTo("Bache grande");
        assertThat(report.getDescription()).isEqualTo("Descripción suficiente");
        assertThat(report.getStatus()).isEqualTo(ReportStatus.REPORTED);
        assertThat(report.getIncident().getPriority()).isNull();
        assertThat(report.getIncident().getAssignedDepartment()).isNull();
        assertThat(report.getIncident().getResolvedAt()).isNull();
        assertThat(report.getIncident().getClosedAt()).isNull();
        assertThat(report.correct(" Bache grande ", "Descripción suficiente", position, now.plusSeconds(3))).isFalse();
        assertThat(report.getUpdatedAt()).isEqualTo(now);
        assertThat(report.correct("Otro bache", report.getDescription(), position, now.plusSeconds(3))).isTrue();
        assertThat(report.getUpdatedAt()).isEqualTo(now.plusSeconds(3));
    }

    @Test
    void unicodeLimitsCountCodePointsAndPreserveInteriorFormatting() {
        assertThat(BusinessText.required(" \t" + "🚦".repeat(150) + "\n", 5, 150)).isEqualTo("🚦".repeat(150));
        assertThat(BusinessText.required("🚦".repeat(5000), 10, 5000)).hasSize(10000);
        assertThat(BusinessText.required("  texto\n  interior  ", 5, 150)).isEqualTo("texto\n  interior");
        for (String value : List.of("abcd", "🚦".repeat(151), "\u2003".repeat(20), "abc\u0000def", "abc\uD800def")) {
            assertThatThrownBy(() -> BusinessText.required(value, 5, 150)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> BusinessText.required(null, 5, 150)).isInstanceOf(ApiException.class);
    }

    @Test
    void coordinateBoundsFinitudeAndSignedZero() {
        assertThat(new Coordinates(-90.0, 180.0, 0.0).getLongitude()).isEqualTo(180);
        assertThat(new Coordinates(-0.0, 0.0, -0.0)).isEqualTo(new Coordinates(0.0, -0.0, 0.0));
        for (Double value : new Double[] { null, 91.0, -91.0, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThatThrownBy(() -> new Coordinates(value, 0.0, null)).isInstanceOf(ApiException.class);
        }
        for (Double value : new Double[] { null, 181.0, -181.0, Double.NaN, Double.NEGATIVE_INFINITY }) {
            assertThatThrownBy(() -> new Coordinates(0.0, value, null)).isInstanceOf(ApiException.class);
        }
        for (Double value : new Double[] { -1.0, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThatThrownBy(() -> new Coordinates(0.0, 0.0, value)).isInstanceOf(ApiException.class);
        }
    }
}
