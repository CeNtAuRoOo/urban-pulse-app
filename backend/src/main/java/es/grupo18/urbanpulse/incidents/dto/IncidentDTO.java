package es.grupo18.urbanpulse.incidents.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;

/**
 * Detalle del expediente operativo. Su versión condiciona las decisiones de prioridad, derivación y ejecución.
 *
 * @param title                etiqueta generada a partir del expediente
 * @param incidentId           UUIDv7
 * @param reportCount          total de reportes, visible en el ámbito global
 * @param validatedReportCount reportes validados
 * @param category             catálogo compartido opcional, incluso si se desactivó posteriormente
 * @param location             coordenadas reales
 * @param status               estado persistido
 * @param priority             ausente hasta la primera decisión
 * @param assignedDepartment   ausente hasta la primera derivación
 * @param createdAt            alta UTC
 * @param updatedAt            última modificación del expediente en UTC
 * @param resolvedAt           última resolución vigente, opcional
 * @param closedAt             cierre definitivo, opcional
 * @param currentAssignment    destino y aceptación actuales, ausente si está en cola o finalizada
 * @param version              versión optimista; distinta de la versión JWT
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IncidentDTO(UUID incidentId, String title, Long reportCount, long validatedReportCount,
        CategoryResponse category, LocationDTO location, IncidentStatus status, IncidentPriority priority,
        DepartmentSummaryDTO assignedDepartment, Instant createdAt, Instant updatedAt, Instant resolvedAt,
        Instant closedAt, long version, CurrentAssignment currentAssignment) {

    /**
     * Referencia mínima al trabajo. La versión exigible es la del expediente contenedor.
     *
     * @param id                     asignación activa
     * @param incidentId             padre de la asignación
     * @param teamId                 destino colectivo
     * @param departmentMembershipId episodio individual
     * @param assignedAt             fecha de distribución
     * @param acceptedAt             primera aceptación
     * @param accepted               indicador derivado
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CurrentAssignment(UUID id, UUID incidentId, UUID teamId, UUID departmentMembershipId,
            Instant assignedAt, Instant acceptedAt, boolean accepted) {
    }

}
