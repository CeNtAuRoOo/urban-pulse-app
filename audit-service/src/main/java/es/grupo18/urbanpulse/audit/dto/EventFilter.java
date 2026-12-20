package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.messaging.EventContract;

/**
 * Predicados conjuntos del registro y de las estadísticas. Un parámetro ausente no limita el resultado.
 *
 * @param fromDate inicio inclusivo del hecho, obligatorio para estadísticas
 * @param toDate fin inclusivo del hecho, obligatorio para estadísticas
 * @param actorId usuario responsable, opcional
 * @param action acción exacta, opcional
 * @param resourceType tipo de recurso, opcional
 * @param resourceId referencia textual, opcional
 * @param reportId reporte asociado, opcional
 * @param incidentId expediente asociado, opcional
 */
public record EventFilter(Instant fromDate, Instant toDate, UUID actorId, String action, String resourceType,
        String resourceId, UUID reportId, UUID incidentId) {
    /**
     * Valida el intervalo original y los límites de texto antes de generar los parámetros SQL.
     *
     * @throws ApiException si el intervalo se invierte o un filtro no se puede representar
     */
    public EventFilter {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) throw ApiException.badRequest();
        check(action, 80); check(resourceType, 80); check(resourceId, 128);
    }
    /** Comprueba las fechas originales antes de redondear para SQL, contando ambos días del calendario UTC. */
    public void requireStatisticsWindow() {
        if (fromDate == null || toDate == null || ChronoUnit.DAYS.between(LocalDate.ofInstant(fromDate, ZoneOffset.UTC),
                LocalDate.ofInstant(toDate, ZoneOffset.UTC)) >= 31) {
            throw ApiException.badRequest();
        }
    }

    /** {@return primer microsegundo incluido o null si no hay límite inferior} */
    public Instant lowerBound() {
        if (fromDate == null || fromDate.getNano() % 1_000 == 0) return fromDate;
        return fromDate.truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS);
    }

    /** {@return último microsegundo incluido o null si no hay límite superior} */
    public Instant upperBound() {
        return toDate == null ? null : toDate.truncatedTo(ChronoUnit.MICROS);
    }

    private static void check(String value, int max) {
        if (value != null && (value.isBlank() || !EventContract.validText(value, max))) throw ApiException.badRequest();
    }
}
