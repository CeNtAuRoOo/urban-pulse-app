package es.grupo18.urbanpulse.shared.time;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Orden temporal de las operaciones persistidas con precisión de microsegundos en PostgreSQL. */
public final class BusinessTime {
    private BusinessTime() {
    }

    /**
     * Selecciona un único instante UTC para el cambio y sus hechos de dominio o auditoría.
     * Las fechas previas proceden de los agregados bloqueados por la operación.
     *
     * @param observed lectura del reloj inyectado
     * @param previous fechas que deben preceder estrictamente al nuevo hecho
     * @return hora del reloj a precisión SQL o el primer microsegundo posterior a todas las fechas
     */
    public static Instant after(Instant observed, Instant... previous) {
        Instant next = observed.truncatedTo(ChronoUnit.MICROS);
        for (Instant value : previous) {
            Instant floor = value.truncatedTo(ChronoUnit.MICROS);
            if (!next.isAfter(floor)) {
                next = floor.plus(1, ChronoUnit.MICROS);
            }
        }
        return next;
    }
}
