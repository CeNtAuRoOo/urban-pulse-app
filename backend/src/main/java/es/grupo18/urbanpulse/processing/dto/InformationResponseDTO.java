package es.grupo18.urbanpulse.processing.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;

/**
 * Respuesta a una solicitud de información del reporte.
 *
 * @param id          respuesta
 * @param reportId    reporte
 * @param reviewId    solicitud atendida
 * @param message     texto
 * @param respondedBy informante visible para el titular y el personal global, null para el resto de lectores
 * @param respondedAt instante
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record InformationResponseDTO(UUID id, UUID reportId, UUID reviewId, String message, UserSummaryDTO respondedBy,
        Instant respondedAt) {
}
