package es.grupo18.urbanpulse.shared.observability;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.LoggerFactory;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Mide tramos internos que HTTP no separa. Nombres y etiquetas proceden de constantes del servidor. El registro
 * reutiliza instrumentos y un error de telemetría no altera la orden ni su excepción.
 *
 * @param registry registro gestionado por Spring Boot
 */
public record OperationMetrics(MeterRegistry registry) {
    /**
     * Distingue la finalización normal de una excepción, sin interpretar el resultado como un commit.
     *
     * @param operation nombre estable de la operación
     * @param action    tramo a medir una sola vez
     * @param <T>       resultado del tramo
     * @return resultado original
     */
    public <T> T measure(String operation, Supplier<T> action) {
        long start = System.nanoTime();
        boolean success = false;
        try {
            T result = action.get();
            success = true;
            return result;
        } finally {
            duration(operation, success ? "success" : "failure", start);
        }
    }

    /**
     * Registra el resultado concreto de un intento con varias salidas posibles.
     *
     * @param operation fase acotada
     * @param outcome   resultado de la fase
     * @param start     lectura inicial de System.nanoTime()
     */
    public void duration(String operation, String outcome, long start) {
        long elapsed = System.nanoTime() - start;
        try {
            registry.timer("urbanpulse.operation", "operation", operation, "outcome", outcome).record(elapsed,
                    TimeUnit.NANOSECONDS);
        } catch (RuntimeException failure) {
            unavailable(failure);
        }
    }

    /**
     * Cuenta una transición que no constituye por sí misma una operación temporizada.
     *
     * @param name nombre de la serie
     * @param tags parejas de dimensión y valor de catálogo cerrado
     */
    public void increment(String name, String... tags) {
        try {
            registry.counter(name, tags).increment();
        } catch (RuntimeException failure) {
            unavailable(failure);
        }
    }

    private static void unavailable(RuntimeException failure) {
        LoggerFactory.getLogger(OperationMetrics.class).atWarn().addKeyValue("event", "METRICS_UNAVAILABLE")
                .addKeyValue("exceptionType", failure.getClass().getSimpleName()).log("Muestra no registrada");
    }
}
