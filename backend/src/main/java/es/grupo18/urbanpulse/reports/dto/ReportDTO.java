package es.grupo18.urbanpulse.reports.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.incidents.dto.LocationDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Detalle autorizado, independiente de JPA; omite atributos opcionales sin valor. Todo el JSON, incluidos
 * nombres/catálogos vigentes y version, participa en la ETag; version por sí sola no es un validador HTTP.
 *
 * @param reportId             UUIDv7
 * @param title                título normalizado
 * @param description          descripción normalizada
 * @param reporter             identidad del titular, omitida en la lectura contextual de un reporte ajeno
 * @param category             catálogo compartido opcional, incluso si se desactivó posteriormente
 * @param location             coordenadas reales
 * @param status               estado persistido
 * @param priority             ausente hasta la primera decisión
 * @param assignedDepartment   departamento actual en la proyección operativa autorizada
 * @param createdAt            alta UTC
 * @param updatedAt            última modificación individual UTC; la reclasificación por sí sola solo actualiza
 *                             Incident
 * @param incidentId           expediente actual
 * @param incidentStatus       estado operativo en el seguimiento validado
 * @param resolvedAt           resolución vigente del expediente visible
 * @param closedAt             cierre definitivo del expediente visible
 * @param associatedAt         incorporación al expediente
 * @param incidentVersion      precondición para clasificación común
 * @param validatedReportCount reportes validados visibles
 * @param version              versión optimista; distinta de la versión JWT
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportDTO(UUID reportId, UUID incidentId, String title, String description, UserSummaryDTO reporter,
        CategoryResponse category, LocationDTO location, ReportStatus status, IncidentPriority priority,
        DepartmentSummaryDTO assignedDepartment, Instant createdAt, Instant updatedAt, IncidentStatus incidentStatus,
        Long validatedReportCount, Long incidentVersion, Instant associatedAt, long version, Instant resolvedAt,
        Instant closedAt) {
}
