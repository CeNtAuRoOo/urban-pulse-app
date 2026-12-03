package es.grupo18.urbanpulse.audit.security;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import es.grupo18.urbanpulse.audit.dto.HistoryEventDTO;

/** Contrato REST v1 independiente del modelo interno del backend; solo capacidades ya autorizadas. */
public record AuthorizedContext(Integer contractVersion, UUID userId, Boolean auditRead, String securityRevision,
        History history) {
    public record History(UUID reportId, UUID incidentId, Instant associatedAt, String status,
            Boolean includeIncidentEvents, Boolean identifyReporter, HistoryEventDTO.Actor visibleReporter,
            Long reportVersion, Long incidentVersion, Map<UUID, String> departmentNames) {
        public History {
            if (departmentNames != null) departmentNames = Map.copyOf(departmentNames);
        }
    }

    /** Rechaza respuestas incompletas/incoherentes, sin tratar omisiones como permisos. */
    public void validate(UUID requestedReport) {
        if (!Integer.valueOf(1).equals(contractVersion) || userId == null || auditRead == null
                || securityRevision == null || securityRevision.isBlank() || securityRevision.length() > 128)
            throw new BackendUnavailableException();
        if (requestedReport == null) {
            if (history != null) throw new BackendUnavailableException();
            return;
        }
        if (history == null || !requestedReport.equals(history.reportId()) || history.incidentId() == null
                || history.associatedAt() == null || history.status() == null
                || !Set.of("REPORTED", "AWAITING_INFORMATION", "VALIDATED", "REJECTED").contains(history.status())
                || history.includeIncidentEvents() == null || history.identifyReporter() == null
                || history.includeIncidentEvents() != "VALIDATED".equals(history.status())
                || history.reportVersion() == null || history.reportVersion() < 0
                || history.incidentVersion() == null || history.incidentVersion() < 0
                || history.departmentNames() == null || history.departmentNames().size() > 1000)
            throw new BackendUnavailableException();
        if (history.identifyReporter()) {
            var reporter = history.visibleReporter();
            if (reporter == null || reporter.id() == null || reporter.displayName() == null
                    || reporter.displayName().isBlank() || reporter.displayName().length() > 240)
                throw new BackendUnavailableException();
        } else if (history.visibleReporter() != null) throw new BackendUnavailableException();
        if (history.departmentNames().values().stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 240))
            throw new BackendUnavailableException();
    }
}
