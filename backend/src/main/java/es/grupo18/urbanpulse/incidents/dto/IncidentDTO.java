package es.grupo18.urbanpulse.incidents.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;

/**
 * Detalle del expediente operativo para personal autorizado. La versión es la precondición de las decisiones de
 * prioridad.
 *
 * @param title                etiqueta generada a partir del expediente
 * @param incidentId           UUIDv7
 * @param reportCount          total de reportes
 * @param validatedReportCount reportes validados
 * @param category             catálogo compartido opcional, incluso si se desactivó posteriormente
 * @param location             coordenadas reales
 * @param status               estado persistido
 * @param priority             ausente hasta la primera decisión
 * @param assignedDepartment   ausente hasta la primera derivación
 * @param createdAt            alta UTC
 * @param updatedAt            última corrección efectiva UTC
 * @param resolvedAt           resolución futura, opcional
 * @param closedAt             cierre definitivo futuro, opcional
 * @param version              versión optimista; distinta de la versión JWT
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IncidentDTO(UUID incidentId, String title, Long reportCount, long validatedReportCount,
        CategoryResponse category, LocationDTO location, IncidentStatus status, IncidentPriority priority,
        DepartmentSummaryDTO assignedDepartment, Instant createdAt, Instant updatedAt, Instant resolvedAt,
        Instant closedAt, long version) {
}
