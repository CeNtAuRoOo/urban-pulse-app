package es.grupo18.urbanpulse.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import es.grupo18.urbanpulse.audit.model.StoredEvent;

/**
 * Detalle para usuarios con permiso general sobre el registro.
 *
 * @param id UUIDv7 único del evento
 * @param schemaVersion versión de transporte
 * @param source servicio emisor
 * @param action acción registrada
 * @param resourceType clase de recurso afectado
 * @param resourceId referencia histórica del recurso
 * @param actorUserId identificador del responsable, opcional para hechos de sistema
 * @param reportId reporte relacionado o null
 * @param incidentId expediente relacionado o null
 * @param occurredAt instante de negocio en UTC
 * @param receivedAt fecha de la primera inserción local
 * @param requestId correlación de operación, opcional en v1 e independiente de los problemas HTTP
 * @param summary texto opcional de mensajes v1
 * @param details atributos originales de la acción
 */
public record EventDTO(UUID id, int schemaVersion, String source, String action, String resourceType,
        String resourceId, UUID actorUserId, UUID reportId, UUID incidentId, Instant occurredAt,
        Instant receivedAt, String requestId, String summary, Map<String, String> details) {
    /**
     * Conserva las referencias del mensaje sin enriquecerlas con datos actuales de otras cuentas.
     *
     * @param stored fila recuperada del registro
     * @return detalle de auditoría para la lectura ya autorizada
     */
    public static EventDTO from(StoredEvent stored) {
        var e = stored.content();
        return new EventDTO(e.id(), e.schemaVersion(), e.source(), e.action(), e.resourceType(), e.resourceId(),
            e.actorUserId(), e.reportId(), e.incidentId(), e.occurredAt(), stored.receivedAt(), e.requestId(), e.summary(), e.details());
    }
}
