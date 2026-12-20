package es.grupo18.urbanpulse.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Coordinates;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.organization.model.CatalogFields;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.dto.WorkRequest;
import es.grupo18.urbanpulse.processing.model.ReportInformationResponse;
import es.grupo18.urbanpulse.processing.model.ReportReview;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

class ProcessingDomainTest {
    private final Instant now = Instant.parse("2026-11-15T10:00:00Z");
    private final User owner = new User("Informante", "synthetic@example.org", "x".repeat(60), java.time.Instant.now());
    private final Report report = new Report(owner, "Aviso válido", "Descripción suficiente",
            new Incident(null, new Location(new Coordinates(0d, 0d, null)), now),
            new Location(new Coordinates(0d, 0d, null)), now);

    @Test
    void nullPresenceCannotBypassDisjointReviewVariants() {
        var request = new ReviewRequest();
        request.setDecision(ReviewDecision.VALIDATE);
        request.setCategoryId(UUID.randomUUID());
        request.validate();
        request.setReason(null);
        assertThatThrownBy(request::validate).isInstanceOf(ApiException.class);
        var rejection = new ReviewRequest();
        rejection.setDecision(ReviewDecision.REJECT);
        rejection.setCategoryId(null);
        rejection.setReason("Motivo");
        assertThatThrownBy(rejection::validate).isInstanceOf(ApiException.class);
    }

    @Test
    void responseCannotTargetAnotherKindOfReviewAndPreservesUnicode() {
        var rejected = new ReportReview(report, owner, ReviewDecision.REJECT, "Motivo", now);
        assertThatThrownBy(() -> new ReportInformationResponse(rejected, owner, "Respuesta", now))
                .isInstanceOf(IllegalArgumentException.class);
        var request = new ReportReview(report, owner, ReviewDecision.REQUEST_INFORMATION, "Datos", now);
        var response = new ReportInformationResponse(request, owner, " 🚦".repeat(1000) + " ", now);
        assertThat(response.getReport()).isSameAs(report);
        assertThat(response.getMessage().codePointCount(0, response.getMessage().length())).isEqualTo(1999);
        for (String text : new String[] { null, "ab", "\u2003".repeat(3), "🚦".repeat(2001), "a\uD800b" }) {
            assertThatThrownBy(() -> new ReportInformationResponse(request, owner, text, now))
                    .isInstanceOf(ApiException.class);
        }
    }

    @Test
    void aggregateNeverReopensRejectedAndDoesNotTouchOriginalReportOnResponse() {
        report.transition(ReportStatus.AWAITING_INFORMATION, now);
        assertThatThrownBy(() -> report.transition(ReportStatus.VALIDATED, now)).isInstanceOf(ApiException.class);
        report.transition(ReportStatus.REPORTED, now);
        assertThat(report.getTitle()).isEqualTo("Aviso válido");
        assertThat(report.getIncident().getCategory()).isNull();
        report.transition(ReportStatus.REJECTED, now);
        for (ReportStatus target : ReportStatus.values()) {
            assertThatThrownBy(() -> report.transition(target, now)).isInstanceOf(ApiException.class);
        }
    }

    /** Las fechas corresponden a la resolución vigente y el cierre es terminal. */
    @Test
    void workDatesAndTerminalState() {
        var incident = report.getIncident();
        incident.refer(new Department(new CatalogFields("Vías", "VI", null), true, Instant.EPOCH), new Category("Viales", null, true),
                now.plusSeconds(1));
        assertThatThrownBy(() -> incident.work(IncidentStatus.RESOLVED, now.plusSeconds(2)))
                .isInstanceOf(ApiException.class);
        incident.work(IncidentStatus.WORK_ASSIGNED, now.plusSeconds(2));
        assertThatThrownBy(() -> incident.work(IncidentStatus.IN_PROGRESS, now)).isInstanceOf(ApiException.class);
        incident.work(IncidentStatus.IN_PROGRESS, now.plusSeconds(3));
        incident.work(IncidentStatus.RESOLVED, now.plusSeconds(4));
        incident.work(IncidentStatus.ASSIGNED_TO_DEPARTMENT, now.plusSeconds(5));
        assertThat(incident.getResolvedAt()).isNull();
        incident.work(IncidentStatus.WORK_ASSIGNED, now.plusSeconds(6));
        incident.work(IncidentStatus.IN_PROGRESS, now.plusSeconds(7));
        incident.work(IncidentStatus.RESOLVED, now.plusSeconds(8));
        incident.work(IncidentStatus.CLOSED, now.plusSeconds(9));
        assertThat(incident.getResolvedAt()).isEqualTo(now.plusSeconds(8));
        assertThat(incident.getClosedAt()).isEqualTo(now.plusSeconds(9));
        for (var status : IncidentStatus.values())
            assertThatThrownBy(() -> incident.work(status, now.plusSeconds(10))).isInstanceOf(ApiException.class);
    }

    /** La presencia de los dos destinos o de campos ajenos invalida la variante. */
    @Test
    void workDisjointTargetsAndReasons() {
        var mapper = JsonMapper.builder().build();
        var body = mapper.createObjectNode().put("expectedIncidentVersion", 0).put("reason", "Reparar");
        assertThatThrownBy(() -> WorkRequest.assign(body)).isInstanceOf(ApiException.class);
        body.put("teamId", UUID.randomUUID().toString());
        assertThat(WorkRequest.assign(body).team()).isNotNull();
        body.put("technicianId", UUID.randomUUID().toString());
        assertThatThrownBy(() -> WorkRequest.assign(body)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> WorkRequest.action(body, false)).isInstanceOf(ApiException.class);
        assertThat(BusinessText.required(" 🚦".trim().repeat(5000), 3, 5000)).hasSize(10000);
        assertThatThrownBy(() -> BusinessText.required("🚦".repeat(5001), 3, 5000)).isInstanceOf(ApiException.class);
    }
}
