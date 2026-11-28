package es.grupo18.urbanpulse.processing.dto;

import java.util.List;

import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/**
 * Página del historial interno de derivaciones.
 *
 * @param data       decisiones ordenadas por fecha y UUID descendentes
 * @param pagination total para el expediente solicitado
 */
public record DepartmentReferralPageDTO(List<DepartmentReferralDTO> data, PageMetadata pagination) {
}
