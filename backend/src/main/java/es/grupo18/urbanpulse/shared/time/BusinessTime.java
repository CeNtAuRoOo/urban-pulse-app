package es.grupo18.urbanpulse.shared.time;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Orden temporal de las operaciones persistidas con precisión de microsegundos en PostgreSQL. */
public final class BusinessTime {
    private BusinessTime() {
    }

    /**
     * Selecciona un único instante UTC para el cambio y sus hechos de dominio o auditoría. Las fechas previas proceden
     * de los agregados bloqueados por la operación.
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

    /**
     * Redondea hacia arriba para excluir filas anteriores al límite solicitado.
     *
     * @param from extremo inferior inclusivo, una vez validado el intervalo original
     * @return primer microsegundo admisible o null si no hay límite
     */
    public static Instant lowerBound(Instant from) {
        if (from == null || from.getNano() % 1_000 == 0)
            return from;
        return from.truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS);
    }

    /**
     * Redondea hacia abajo para excluir filas posteriores al límite solicitado.
     *
     * @param to extremo superior inclusivo, una vez validado el intervalo original
     * @return último microsegundo admisible o null si no hay límite
     */
    public static Instant upperBound(Instant to) {
        return to == null ? null : to.truncatedTo(ChronoUnit.MICROS);
    }
}
