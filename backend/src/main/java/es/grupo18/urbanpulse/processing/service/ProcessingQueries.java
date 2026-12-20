package es.grupo18.urbanpulse.processing.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.dto.DepartmentReferralDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionDTO;
import es.grupo18.urbanpulse.processing.dto.PublicReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewOutcomeDTO;
import es.grupo18.urbanpulse.processing.model.PriorityDecision;
import es.grupo18.urbanpulse.processing.model.ReportInformationResponse;
import es.grupo18.urbanpulse.processing.model.ReportReview;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.repository.DepartmentReferralRepository;
import es.grupo18.urbanpulse.processing.repository.PriorityDecisionRepository;
import es.grupo18.urbanpulse.processing.repository.ReportInformationResponseRepository;
import es.grupo18.urbanpulse.processing.repository.ReportReviewRepository;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportAccess;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;

/** Lecturas dentro de la instantánea de ProcessingService. Cada detalle comprueba también el identificador padre. */
@Component
@RequiredArgsConstructor
final class ProcessingQueries {
    private final ReportAccess access;
    private final IncidentAccess incidentAccess;
    private final ReportReviewRepository reviews;
    private final PriorityDecisionRepository priorities;
    private final ReportInformationResponseRepository responses;
    private final DepartmentReferralRepository referrals;
    private final CursorCodec cursors;

    CursorPage<DepartmentReferralDTO> referrals(UUID actor, long version, UUID id, String cursor, int size) {
        User user = incidentAccess.account(actor, version, false);
        incidentAccess.operational(user, id, false);
        IncidentAccess.requireStaff(user);
        var window = cursors.open(cursor, size, "incidents/referrals/referredAt:desc,id:desc", actor, id);
        var rows = referrals.history(id, window.at(), window.id(), Limit.of(window.limit()));
        return window.page(rows, referral -> referral.getReferredAt(), referral -> referral.getId())
                .map(DepartmentReferralDTO::from);
    }

    DepartmentReferralDTO referral(UUID actor, long version, UUID id, UUID child) {
        User user = incidentAccess.account(actor, version, false);
        incidentAccess.operational(user, id, false);
        IncidentAccess.requireStaff(user);
        return DepartmentReferralDTO
                .from(referrals.findByIdAndIncident_Id(child, id).orElseThrow(ProcessingQueries::notFound));
    }

    CursorPage<ReviewDTO> reviews(UUID actor, long tokenVersion, UUID id, String cursor, int size) {
        Report report = authorize(actor, tokenVersion, id, true);
        var window = cursors.open(cursor, size, "reports/reviews/reviewedAt:desc,id:desc", actor, id,
                report.getIncident().getId(), report.getAssociatedAt());
        var rows = reviews.history(id, window.at(), window.id(), Limit.of(window.limit()));
        return window.page(rows, review -> review.getReviewedAt(), review -> review.getId())
                .map(ProcessingQueries::dto);
    }

    ReviewDTO review(UUID actor, long tokenVersion, UUID id, UUID child) {
        authorize(actor, tokenVersion, id, true);
        return dto(reviews.findByIdAndReport_Id(child, id).orElseThrow(ProcessingQueries::notFound));
    }

    CursorPage<PriorityDecisionDTO> priorities(UUID actor, long tokenVersion, UUID id, String cursor, int size) {
        incidentAccess.operational(incidentAccess.account(actor, tokenVersion, false), id, false);
        var window = cursors.open(cursor, size, "incidents/priorities/decidedAt:desc,id:desc", actor, id);
        var rows = priorities.history(id, window.at(), window.id(), Limit.of(window.limit()));
        return window.page(rows, decision -> decision.getDecidedAt(), decision -> decision.getId())
                .map(ProcessingQueries::dto);
    }

    PriorityDecisionDTO priority(UUID actor, long tokenVersion, UUID id, UUID child) {
        incidentAccess.operational(incidentAccess.account(actor, tokenVersion, false), id, false);
        return dto(priorities.findByIdAndIncident_Id(child, id).orElseThrow(ProcessingQueries::notFound));
    }

    CursorPage<InformationResponseDTO> responses(UUID actor, long tokenVersion, UUID id, String cursor, int size) {
        User user = incidentAccess.account(actor, tokenVersion, false);
        Report report = access.visible(user, id, false);
        boolean identify = ReportAccess.canIdentifyReporter(user, report);
        var window = cursors.open(cursor, size, "reports/responses/respondedAt:desc,id:desc", actor, id,
                report.getIncident().getId(), report.getAssociatedAt(), identify);
        var rows = responses.history(id, window.at(), window.id(), Limit.of(window.limit()));
        return window.page(rows, response -> response.getRespondedAt(), response -> response.getId())
                .map(row -> dto(row, identify));
    }

    InformationResponseDTO response(UUID actor, long tokenVersion, UUID id, UUID child) {
        User user = incidentAccess.account(actor, tokenVersion, false);
        boolean identify = ReportAccess.canIdentifyReporter(user, access.visible(user, id, false));
        return dto(responses.findByIdAndReport_Id(child, id).orElseThrow(ProcessingQueries::notFound), identify);
    }

    ReviewOutcomeDTO outcome(UUID actor, long tokenVersion, UUID id) {
        Report report = authorize(actor, tokenVersion, id, false);
        PublicReviewDTO latest = reviews.findFirstByReport_IdOrderByReviewedAtDescIdDesc(id)
                .map(r -> new PublicReviewDTO(r.getDecision(), r.getReviewedAt(), r.getResultingStatus(),
                        r.getDecision() == ReviewDecision.VALIDATE ? null : r.getReason(), "Ayuntamiento"))
                .orElse(null);
        return new ReviewOutcomeDTO(id, report.getStatus(), report.getStatus() == ReportStatus.AWAITING_INFORMATION,
                latest);
    }

    private Report authorize(UUID actor, long version, UUID id, boolean internal) {
        User user = incidentAccess.account(actor, version, false);
        Report report = access.visible(user, id, false);
        if (internal)
            IncidentAccess.requireStaff(user);
        return report;
    }

    static ReviewDTO dto(ReportReview r) {
        return new ReviewDTO(r.getId(), r.getReport().getId(), r.getDecision(), r.getReason(),
                UserSummaryDTO.from(r.getReviewedBy()), r.getReviewedAt(), r.getResultingStatus());
    }

    static PriorityDecisionDTO dto(PriorityDecision d) {
        return new PriorityDecisionDTO(d.getId(), d.getIncident().getId(),
                d.getDepartment() == null ? null : d.getDepartment().getId(), d.getPriority(), d.getSource(),
                d.getJustification(), UserSummaryDTO.from(d.getDecidedBy()), d.getDecidedAt());
    }

    /**
     * La pertenencia al equipo ejecutor no habilita por sí sola el acceso a la identidad.
     *
     * @param r        respuesta de un reporte ya autorizado
     * @param identify true para titular, ADMIN u OPERATOR
     * @return respuesta con respondedBy nulo en la lectura ajena por coordinación o ejecución
     */
    static InformationResponseDTO dto(ReportInformationResponse r, boolean identify) {
        return new InformationResponseDTO(r.getId(), r.getReport().getId(), r.getReview().getId(), r.getMessage(),
                identify ? UserSummaryDTO.from(r.getRespondedBy()) : null, r.getRespondedAt());
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "PROCESSING_RESOURCE_NOT_FOUND", "Recurso no encontrado.");
    }
}
