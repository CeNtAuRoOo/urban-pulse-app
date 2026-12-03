package es.grupo18.urbanpulse.audit.dto;

import java.util.List;

/** Recuentos sobre todos los eventos filtrados; días UTC no vacíos. */
public record StatisticsDTO(long totalEvents, List<Count> byAction, List<Count> byResourceType, List<Count> byDay) {
    public record Count(String key, long count) { }
}
