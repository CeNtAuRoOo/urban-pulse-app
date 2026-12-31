package es.grupo18.urbanpulse.reports.repository;

import java.time.Instant;
import java.util.UUID;

import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Proyección de los listados. El catálogo opcional aporta sus cuatro campos públicos. La prioridad se filtra según el
 * ámbito al proyectar la respuesta. No se carga el expediente ni sus fórmulas.
 *
 * @param id         identificador del reporte
 * @param incidentId padre actual
 * @param title      asunto del aviso
 * @param category   categoría del padre, si existe
 * @param location   ubicación del reporte
 * @param status     estado de validación
 * @param priority   prioridad del padre
 * @param createdAt  alta y primera clave de ordenación
 * @param updatedAt  última modificación
 * @param version    versión del reporte
 */
public record ReportRow(UUID id, UUID incidentId, String title, Category category, Location location,
        ReportStatus status, IncidentPriority priority, Instant createdAt, Instant updatedAt, long version) {
}
