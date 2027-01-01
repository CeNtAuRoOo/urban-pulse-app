package es.grupo18.urbanpulse.incidents.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Criterios de la bandeja. La ruta decide el ámbito, que no forma parte del modelo enlazable.
 *
 * @param filters         selección común a las dos bandejas
 * @param departmental    restringe a unidades coordinadas por la cuenta
 * @param unassigned      presencia o ausencia de unidad, null para omitir el filtro
 * @param reviewComplete  exige revisión completa con al menos un reporte validado
 * @param readyForRouting exige además prioridad, categoría disponible y ausencia de conflicto de interés
 */
public record IncidentDirectory(Filters filters, boolean departmental, Boolean unassigned, boolean reviewComplete,
        boolean readyForRouting) {
    /**
     * Reúne las condiciones que se pueden solicitar en ambos ámbitos de lectura.
     *
     * @param status       estado operativo
     * @param categoryId   categoría, incluidas las históricas inactivas
     * @param createdFrom  límite inferior inclusivo
     * @param createdTo    límite superior inclusivo
     * @param priority     prioridad exacta
     * @param sort         orden de prioridad opcional
     * @param departmentId unidad responsable
     */
    public record Filters(IncidentStatus status, UUID categoryId, Instant createdFrom, Instant createdTo,
            IncidentPriority priority, String sort, UUID departmentId) {
    }

    /**
     * Crea el filtro de la bandeja general con sus condiciones de tramitación adicionales.
     *
     * @param filters         filtros comunes
     * @param unassigned      filtro de asignación de departamento
     * @param reviewComplete  solo con revisión completada
     * @param readyForRouting solo listos para derivar
     * @return selección global, sujeta a permiso de operación o administración
     */
    public static IncidentDirectory global(Filters filters, Boolean unassigned, Boolean reviewComplete,
            Boolean readyForRouting) {
        return new IncidentDirectory(filters, false, unassigned, Boolean.TRUE.equals(reviewComplete),
                Boolean.TRUE.equals(readyForRouting));
    }

    /**
     * Limita la consulta a los criterios combinables con los departamentos del coordinador.
     *
     * @param filters filtros comunes
     * @return selección dentro de la coordinación vigente del actor
     */
    public static IncidentDirectory coordinated(Filters filters) {
        return new IncidentDirectory(filters, true, null, false, false);
    }

    void validate() {
        if (filters.departmentId() != null && unassigned != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "Filtros departamentales incompatibles.");
        }
        if (filters.createdFrom() != null && filters.createdTo() != null
                && filters.createdFrom().isAfter(filters.createdTo())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "El intervalo de creación está invertido.");
        }
        validateSort(filters.sort());
    }

    static void validateSort(String sort) {
        if (sort != null && !List.of("priority,asc", "priority,desc").contains(sort)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Orden no admitido.");
        }
    }
}
