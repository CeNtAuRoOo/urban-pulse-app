package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;

/** Contrato interno v1. No contiene JWT, secretos, email, roles ni entidades completas. */
public record AuditAccessDTO(int contractVersion, UUID userId, boolean auditRead, String securityRevision,
        HistoryContext history) {
    /** Capacidades de proyección resueltas por el backend para un reporte ya autorizado. */
    public record HistoryContext(UUID reportId, UUID incidentId, Instant associatedAt, String status,
            boolean includeIncidentEvents, boolean identifyReporter, UserSummaryDTO visibleReporter,
            long reportVersion, long incidentVersion, Map<UUID, String> departmentNames) { }
}
