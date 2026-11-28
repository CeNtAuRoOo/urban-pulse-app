package es.grupo18.urbanpulse.processing.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Contrato de Tramitación.
 *
 * @param decision        decisión pública
 * @param reviewedAt      instante
 * @param resultingStatus estado persistido al revisar
 * @param reason          motivo solo para rechazo o solicitud
 * @param responsible     identificación institucional sin identidad personal
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PublicReviewDTO(ReviewDecision decision, Instant reviewedAt, ReportStatus resultingStatus, String reason,
        String responsible) {
}
