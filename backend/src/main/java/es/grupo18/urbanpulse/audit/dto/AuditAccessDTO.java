package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;

/**
 * Contrato interno de autorización. La igualdad de dos lecturas permite detectar un cambio de ámbito o de permisos
 * durante la consulta. Cada petición vuelve a comprobar la identidad.
 *
 * @param contractVersion  versión de la representación interna de autorización
 * @param userId           usuario cuya credencial se ha comprobado
 * @param auditRead        permiso de consulta general, independiente del acceso a un reporte
 * @param securityRevision huella de sujeto, versión de credencial y roles globales
 * @param history          alcance de un historial concreto o null al consultar el permiso general
 */
public record AuditAccessDTO(int contractVersion, UUID userId, boolean auditRead, String securityRevision,
        HistoryContext history) {
    /**
     * Proyección permitida para un único reporte. Las referencias históricas por sí solas no conceden acceso.
     *
     * @param reportId              reporte al que se limita la proyección
     * @param incidentId            expediente al que pertenece actualmente
     * @param associatedAt          inicio inclusivo del tramo operativo de esta asociación
     * @param status                estado actual del reporte
     * @param includeIncidentEvents si procede mostrar actividad del expediente por estar validado
     * @param identifyReporter      si el lector puede identificar al informante
     * @param visibleReporter       identidad pública mínima del informante o null si debe ocultarse
     * @param reportVersion         versión usada al autorizar el reporte
     * @param incidentVersion       versión de su expediente
     * @param departmentNames       nombres de hasta mil destinos distintos desde la asociación
     */
    public record HistoryContext(UUID reportId, UUID incidentId, Instant associatedAt, String status,
            boolean includeIncidentEvents, boolean identifyReporter, UserSummaryDTO visibleReporter, long reportVersion,
            long incidentVersion, Map<UUID, String> departmentNames) {
    }
}
