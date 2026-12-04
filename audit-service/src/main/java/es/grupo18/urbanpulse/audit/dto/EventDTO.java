package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import es.grupo18.urbanpulse.audit.model.StoredEvent;

public record EventDTO(UUID id, int schemaVersion, String source, String action, String resourceType,
        String resourceId, UUID actorUserId, UUID reportId, UUID incidentId, Instant occurredAt,
        Instant receivedAt, String requestId, String summary, Map<String, String> details) {
    public static EventDTO from(StoredEvent stored) {
        var e = stored.content();
        return new EventDTO(e.id(), e.schemaVersion(), e.source(), e.action(), e.resourceType(), e.resourceId(),
            e.actorUserId(), e.reportId(), e.incidentId(), e.occurredAt(), stored.receivedAt(), e.requestId(), e.summary(), e.details());
    }
}
