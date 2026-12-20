package es.grupo18.urbanpulse.reports.model;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Coordinates;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.processing.model.PriorityDecision;
import es.grupo18.urbanpulse.processing.model.PrioritySource;
import es.grupo18.urbanpulse.processing.model.ReportReview;
import es.grupo18.urbanpulse.processing.model.ReportStatusChange;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.shared.error.ApiException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProcessingStructuresTest {
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final User actor = new User("Usuario", "synthetic@example.org", "x".repeat(60), java.time.Instant.now());
    private final Report report = new Report(actor, "Aviso válido", "Descripción suficiente",
            new Incident(null, new Location(new Coordinates(0.0, 0.0, null)), now),
            new Location(new Coordinates(0.0, 0.0, null)), now);

    @Test
    void reviewsRequireReasonForRejectionAndInformationAndValidateOptionalReason() {
        for (ReviewDecision decision : List.of(ReviewDecision.REJECT, ReviewDecision.REQUEST_INFORMATION)) {
            for (String text : List.of("ab", " ", "\u2003".repeat(3), "🚦".repeat(2001))) {
                assertThatThrownBy(() -> new ReportReview(report, actor, decision, text, now))
                        .isInstanceOf(ApiException.class);
            }
            assertThat(new ReportReview(report, actor, decision, " abc ", now).getReason()).isEqualTo("abc");
            assertThat(new ReportReview(report, actor, decision, "🚦".repeat(2000), now).getReason()).hasSize(4000);
        }
        for (ReviewDecision decision : List.of(ReviewDecision.REJECT, ReviewDecision.REQUEST_INFORMATION)) {
            assertThatThrownBy(() -> new ReportReview(report, actor, decision, null, now))
                    .isInstanceOf(ApiException.class);
        }
        assertThat(new ReportReview(report, actor, ReviewDecision.VALIDATE, null, now).getReason()).isNull();
        for (String reason : List.of("abc", " ", "🚦".repeat(2000))) {
            assertThatThrownBy(() -> new ReportReview(report, actor, ReviewDecision.VALIDATE, reason, now))
                    .isInstanceOf(ApiException.class);
        }
        assertThat(
                new ReportReview(report, actor, ReviewDecision.REQUEST_INFORMATION, "motivo", now).getResultingStatus())
                        .isEqualTo(ReportStatus.AWAITING_INFORMATION);
    }

    @Test
    void transitionsBoundOptionalTextsWithoutInventingBusinessRequirements() {
        var change = transition("🚦".repeat(2000), "🚦".repeat(5000));
        assertThat(change.getReason()).hasSize(4000);
        assertThat(change.getResolutionNotes()).hasSize(10000);
        assertThat(transition(null, null).getChangedBy()).isNull();
        assertThat(transition(" ", "").getReason()).isEqualTo(" ");
        assertThatThrownBy(() -> transition("🚦".repeat(2001), null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> transition(null, "🚦".repeat(5001))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new ReportStatusChange(report, null, ReportStatus.REPORTED, actor, null, null, now))
                .isInstanceOf(NullPointerException.class);
        for (ReportStatus target : ReportStatus.values()) {
            assertThatThrownBy(() -> new ReportStatusChange(report, target, target, actor, null, null, now))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new ReportStatusChange(report, ReportStatus.REPORTED, ReportStatus.REPORTED, actor,
                null, null, now)).isInstanceOf(IllegalArgumentException.class);
        assertThat(List.of(ReportStatus.values())).extracting((ReportStatus status) -> status.name())
                .doesNotContain("REOPENED");
    }

    @Test
    void prioritiesRequireNormalizedJustificationAndMandatoryReferences() {
        for (String text : new String[] { null, "", "ab", "\u2003".repeat(3), "🚦".repeat(2001) }) {
            assertThatThrownBy(() -> priority(text)).isInstanceOf(ApiException.class);
        }
        assertThat(priority(" abc ").getJustification()).isEqualTo("abc");
        assertThat(priority("🚦".repeat(2000)).getJustification()).hasSize(4000);
        assertThatThrownBy(() -> new PriorityDecision(report.getIncident(), null, IncidentPriority.HIGH,
                PrioritySource.MANUAL, "abc", now)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(
                () -> new PriorityDecision(report.getIncident(), actor, null, PrioritySource.MANUAL, "abc", now))
                        .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(
                () -> new PriorityDecision(report.getIncident(), actor, IncidentPriority.HIGH, null, "abc", now))
                        .isInstanceOf(NullPointerException.class);
    }

    private ReportStatusChange transition(String reason, String notes) {
        return new ReportStatusChange(report, ReportStatus.REPORTED, ReportStatus.AWAITING_INFORMATION, null, reason,
                notes, now);
    }

    private PriorityDecision priority(String text) {
        return new PriorityDecision(report.getIncident(), actor, IncidentPriority.HIGH, PrioritySource.MANUAL, text,
                now);
    }
}
