package es.grupo18.urbanpulse.processing.dto;

import java.util.List;

import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/**
 * Página SQL de recursos autorizados.
 *
 * @param data       recursos de la página
 * @param pagination totales filtrados por reporte
 */
public record InformationResponsePageDTO(List<InformationResponseDTO> data, PageMetadata pagination) {
}
