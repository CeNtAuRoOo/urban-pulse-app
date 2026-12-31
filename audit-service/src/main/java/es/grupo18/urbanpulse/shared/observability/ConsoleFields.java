package es.grupo18.urbanpulse.shared.observability;

import java.util.Set;

import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Conserva el formato Logstash de Spring Boot. Los mensajes de bibliotecas pueden contener SQL, URL o cuerpos AMQP,
 * incluso sin traza. Solo el código propio con evento estructurado aporta texto de diagnóstico.
 */
public final class ConsoleFields implements StructuredLoggingJsonMembersCustomizer<ILoggingEvent> {

    // Las ampliaciones requieren revisar los datos antes de enviarlos a stdout.
    private static final Set<String> DIAGNOSTICS = Set.of("event", "route", "status", "operation", "outcome",
            "durationMs", "reason", "attempt", "exceptionType", "eventId", "incidentId", "reportId", "action", "phase",
            "version", "inserted", "enabled", "pending", "oldestSeconds", "failed", "sha256", "codes", "users", "bytes",
            "objectId", "primaryType", "cleanupType", "referenced", "verification");

    /** Spring Boot instancia este personalizador al configurar la consola. */
    public ConsoleFields() {
    }

    @Override
    public void customize(JsonWriter.Members<ILoggingEvent> fields) {
        fields.add("utc", entry -> entry.getInstant().toString());
        fields.add("description", entry -> applicationEvent(entry) ? entry.getMessage() : "Aviso del proceso");
        fields.add("causeType",
                entry -> entry.getThrowableProxy() == null ? null : entry.getThrowableProxy().getClassName())
                .whenNotNull();
        fields.add("requestId", entry -> entry.getMDCPropertyMap().get("requestId")).whenNotNull();
        fields.add().usingPairs((entry, sink) -> {
            if (applicationEvent(entry)) {
                entry.getKeyValuePairs().forEach(pair -> {
                    if (pair.value != null && DIAGNOSTICS.contains(pair.key))
                        sink.accept(pair.key, pair.value);
                });
            }
        });
    }

    private static boolean applicationEvent(ILoggingEvent entry) {
        return entry.getLoggerName().startsWith("es.grupo18.urbanpulse.") && entry.getKeyValuePairs() != null
                && entry.getKeyValuePairs().stream().anyMatch(pair -> pair.key.equals("event"));
    }
}
