package es.grupo18.urbanpulse.audit.security;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import es.grupo18.urbanpulse.audit.dto.HistoryEventDTO;

/**
 * Contrato interno de autorización. La igualdad de dos lecturas permite
 * detectar un cambio
 * de ámbito o de permisos durante la consulta. Cada petición vuelve a comprobar
 * la identidad.
 *
 * @param contractVersion  versión de la representación interna de autorización
 * @param userId           usuario cuya credencial se ha comprobado
 * @param auditRead        permiso de consulta general, independiente del acceso
 *                         a un reporte
 * @param securityRevision huella de sujeto, versión de credencial y roles
 *                         globales
 * @param history          alcance de un historial concreto o null al consultar
 *                         el permiso general
 */
public record AuthorizedContext(Integer contractVersion, UUID userId, Boolean auditRead, String securityRevision,
        History history) {
    /**
     * Proyección permitida para un único reporte. Las referencias históricas por sí
     * solas no conceden acceso.
     *
     * @param reportId              reporte al que se limita la proyección
     * @param incidentId            expediente al que pertenece actualmente
     * @param associatedAt          inicio inclusivo del tramo operativo de esta
     *                              asociación
     * @param status                estado actual del reporte
     * @param includeIncidentEvents si procede mostrar actividad del expediente por
     *                              estar validado
     * @param identifyReporter      si el lector puede identificar al informante
     * @param visibleReporter       identidad pública mínima del informante o null
     *                              si debe ocultarse
     * @param reportVersion         versión usada al autorizar el reporte
     * @param incidentVersion       versión de su expediente
     * @param departmentNames       nombres de hasta mil destinos distintos desde la
     *                              asociación
     */
    public record History(UUID reportId, UUID incidentId, Instant associatedAt, String status,
            Boolean includeIncidentEvents, Boolean identifyReporter, HistoryEventDTO.Actor visibleReporter,
            Long reportVersion, Long incidentVersion, Map<UUID, String> departmentNames) {
        /**
         * Conserva una copia de los destinos para poder comparar ambas decisiones de
         * acceso.
         */
        public History {
            if (departmentNames != null)
                departmentNames = Map.copyOf(departmentNames);
        }
    }

    /**
     * Comprueba la correspondencia con el recurso solicitado antes de usar datos
     * delegados.
     *
     * @param requestedReport identificador solicitado o null en la consulta de
     *                        permisos generales
     * @throws BackendUnavailableException si falta una decisión, se contradicen sus
     *                                     campos o se excede el límite
     */
    public void validate(UUID requestedReport) {
        if (!Integer.valueOf(1).equals(contractVersion) || userId == null || auditRead == null
                || securityRevision == null || securityRevision.isBlank() || securityRevision.length() > 128)
            throw new BackendUnavailableException();
        if (requestedReport == null) {
            if (history != null)
                throw new BackendUnavailableException();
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
            if (reporter == null || reporter.id() == null || !validName(reporter.displayName()))
                throw new BackendUnavailableException();
        } else if (history.visibleReporter() != null)
            throw new BackendUnavailableException();
        if (history.departmentNames().values().stream().anyMatch(v -> !validName(v)))
            throw new BackendUnavailableException();
    }

    private static boolean validName(String value) {
        return value != null && !value.isBlank() && value.codePointCount(0, value.length()) <= 120
                && value.codePoints().noneMatch(cp -> cp == 0 || Character.getType(cp) == Character.SURROGATE);
    }
}
