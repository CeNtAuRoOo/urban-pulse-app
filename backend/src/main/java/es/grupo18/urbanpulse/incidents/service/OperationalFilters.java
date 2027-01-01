package es.grupo18.urbanpulse.incidents.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Selección común del panel. Sin fechas se incluye todo el histórico autorizado.
 *
 * @param status estado actual
 * @param categoryId categoría actual, también histórica
 * @param priority prioridad actual
 * @param departmentId unidad responsable
 * @param from primera fecha civil de alta incluida
 * @param to última fecha civil de alta incluida
 */
public record OperationalFilters(IncidentStatus status, UUID categoryId, IncidentPriority priority, UUID departmentId,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

    /** Calendario del municipio, independiente de la zona de la JVM y de la conexión. */
    public static final ZoneId ZONE = ZoneId.of("Europe/Madrid");

    /** Comprueba el par de límites tras el enlace de parámetros HTTP. */
    public void validate() {
        if ((from == null) != (to == null) || (from != null && (from.getYear() < 1 || to.getYear() > 9999
                || to.isBefore(from) || to.isAfter(from.plusDays(89))))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "Indica ambas fechas de alta, en orden y con un máximo de 90 días.");
        }
    }
}
