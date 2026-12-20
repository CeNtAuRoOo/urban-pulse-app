package es.grupo18.urbanpulse.audit.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.constraints.*;

/**
 * Hecho de transporte v1/v2. La hora de recepción pertenece únicamente al receptor.
 * Las referencias identifican hechos históricos y no otorgan acceso.
 *
 * @param id UUIDv7 único e inmutable, también al reintentar
 * @param schemaVersion versión de la ruta AMQP
 * @param source origen municipal
 * @param action acción del catálogo de la versión
 * @param resourceType tipo de objeto
 * @param resourceId UUID canónico del recurso
 * @param actorUserId actor o null para acciones de sistema
 * @param reportId reporte si corresponde
 * @param incidentId expediente si corresponde
 * @param occurredAt hora de negocio UTC de precisión máxima de microsegundos
 * @param requestId correlación opcional en v1 y UUID de transacción obligatorio en v2
 * @param summary resumen opcional exclusivo de v1
 * @param details atributos cerrados de la acción
 */
public record AuditMessage(
        @NotNull UUID id, @Min(1) @Max(2) int schemaVersion,
        @NotBlank @Pattern(regexp = "urbanpulse-backend") String source,
        @NotBlank @Size(max = 80) String action,
        @NotBlank @Size(max = 80) String resourceType,
        @NotBlank @Size(max = 128) String resourceId,
        UUID actorUserId, UUID reportId, UUID incidentId,
        @NotNull Instant occurredAt,
        String requestId,
        String summary,
        @NotNull Map<String, String> details) {
    /**
     * Inmoviliza los detalles del hecho antes de validarlo y compararlo con posibles reentregas.
     */
    public AuditMessage {
        if (details != null) details = Map.copyOf(details);
    }
}
