package es.grupo18.urbanpulse.audit.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.constraints.*;

/** Envoltorio de transporte v1/v2. receivedAt pertenece únicamente al receptor. */
public record AuditMessage(
        @NotNull UUID id, @Min(1) @Max(2) int schemaVersion,
        @NotBlank @Pattern(regexp = "urbanpulse-backend") String source,
        @NotBlank @Size(max = 80) String action,
        @NotBlank @Size(max = 80) String resourceType,
        @NotBlank @Size(max = 128) String resourceId,
        UUID actorUserId, UUID reportId, UUID incidentId,
        @NotNull Instant occurredAt,
        @Size(min = 1, max = 128) String requestId,
        @Size(min = 1, max = 500) String summary,
        @NotNull Map<String, String> details) {
    public AuditMessage {
        if (details != null) details = Map.copyOf(details);
    }
}
