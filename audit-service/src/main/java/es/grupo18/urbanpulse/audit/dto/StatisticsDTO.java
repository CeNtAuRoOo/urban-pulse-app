package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.List;

/**
 * Recuentos exactos sobre los hechos que cumplen todos los filtros de la consulta.
 *
 * @param fromDate extremo inicial inclusivo solicitado
 * @param toDate extremo final inclusivo solicitado
 * @param totalEvents hechos en el intervalo, independientemente de las páginas leídas
 * @param byAction recuentos por acción
 * @param byResourceType recuentos por clase de recurso
 * @param byDay recuentos por fecha UTC, sin días vacíos
 */
public record StatisticsDTO(Instant fromDate, Instant toDate, long totalEvents, List<Count> byAction,
        List<Count> byResourceType, List<Count> byDay) {
    /**
     * Agrupación observada en la consulta.
     *
     * @param key acción, tipo o fecha ISO según la dimensión
     * @param count número de eventos del grupo
     */
    public record Count(String key, long count) { }
}
