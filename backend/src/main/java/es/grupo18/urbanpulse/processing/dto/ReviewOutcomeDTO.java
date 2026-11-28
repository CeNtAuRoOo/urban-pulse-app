package es.grupo18.urbanpulse.processing.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Contrato de Tramitación.
 *
 * @param reportId           reporte
 * @param status             estado vigente
 * @param informationPending si la última solicitud sigue pendiente
 * @param latestReview       última revisión o null antes de la primera
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewOutcomeDTO(UUID reportId, ReportStatus status, boolean informationPending,
        PublicReviewDTO latestReview) {
}
