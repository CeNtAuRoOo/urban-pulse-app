package es.grupo18.urbanpulse.processing.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Contrato de Tramitación.
 *
 * @param id              revisión
 * @param reportId        reporte
 * @param decision        decisión
 * @param reason          motivo interno histórico o público de rechazo/solicitud
 * @param reviewedBy      responsable interno
 * @param reviewedAt      instante
 * @param resultingStatus estado persistido al revisar
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewDTO(UUID id, UUID reportId, ReviewDecision decision, String reason, UserSummaryDTO reviewedBy,
        Instant reviewedAt, ReportStatus resultingStatus) {
}
