package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Hecho del historial funcional con los campos que permite la autorización vigente.
 *
 * @param id identidad del hecho original, útil para deduplicar tras refrescar
 * @param eventType tipo funcional de actividad
 * @param occurredAt hora de negocio del hecho
 * @param actor informante visible o null para omitirlo
 * @param summary texto público de la actividad
 * @param details atributos expresamente comunicables para el tipo de actividad
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HistoryEventDTO(UUID id, String eventType, Instant occurredAt, Actor actor, String summary, Map<String, String> details) {
    /**
     * Identidad mínima de la persona que presentó el reporte.
     *
     * @param id cuenta identificable según la decisión del dominio
     * @param displayName nombre público vigente
     */
    public record Actor(UUID id, String displayName) { }
}
