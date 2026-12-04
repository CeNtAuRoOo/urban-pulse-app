package es.grupo18.urbanpulse.organization.dto;

import java.util.List;

import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/**
 * Página de catálogo municipal.
 *
 * @param <T>        proyección de catálogo
 *
 * @param items      filas ordenadas
 * @param pagination totales con los mismos filtros
 */
public record MunicipalPage<T>(List<T> items, PageMetadata pagination) {
}
