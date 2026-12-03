package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Proyección funcional compatible con el historial vigente, sin el contenido interno del registro. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HistoryEventDTO(UUID id, String eventType, Instant occurredAt, Actor actor, String summary, Map<String, String> details) {
    public record Actor(UUID id, String displayName) { }
}
