package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.UUID;
import es.grupo18.urbanpulse.audit.exception.ApiException;

/** Límites temporales inclusivos; mismos filtros en colección y agregaciones. */
public record EventFilter(Instant fromDate, Instant toDate, UUID actorId, String action, String resourceType,
        String resourceId, UUID reportId, UUID incidentId) {
    public EventFilter {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) throw ApiException.badRequest();
        check(action, 80); check(resourceType, 80); check(resourceId, 128);
    }
    private static void check(String value, int max) {
        if (value != null && (value.isBlank() || value.length() > max)) throw ApiException.badRequest();
    }
}
