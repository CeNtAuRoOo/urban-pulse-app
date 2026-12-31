package es.grupo18.urbanpulse.audit.outbox;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** El registro local requiere la transacción que confirma el hecho de negocio. */
public interface AuditRecorder {
    /**
     * Añade el hecho a la misma transacción de negocio. Un fallo obliga a revertirla. La correlación es común a la
     * transacción y se conserva en las reentregas.
     *
     * @param action     acción del catálogo v2
     * @param resource   tipo de recurso
     * @param resourceId recurso afectado
     * @param actor      sujeto que causa el hecho o null en tareas internas
     * @param reportId   reporte asociado, si procede
     * @param incidentId incidencia asociada, si procede
     * @param occurredAt instante de negocio, truncado a microsegundos al persistir
     * @param details    atributos permitidos por el contrato
     * @return UUIDv7 estable del hecho, que se conserva al reintentar el envío
     */
    UUID record(String action, String resource, UUID resourceId, UUID actor, UUID reportId, UUID incidentId,
            Instant occurredAt, Map<String, String> details);

    /**
     * Registra los efectos de una misma operación en bloques, sin confirmar por separado. El fallo de un bloque
     * revierte también los anteriores junto con la operación de negocio.
     *
     * @param actor      sujeto de la operación
     * @param occurredAt instante común, truncado a microsegundos al persistir
     * @param facts      hechos que comparten actor y fecha, con un identificador distinto por hecho
     */
    void recordAll(UUID actor, Instant occurredAt, List<Fact> facts);

    /**
     * Describe un efecto individual antes de asignarle el UUID y la correlación del lote.
     *
     * @param action     acción v2
     * @param resource   tipo de recurso
     * @param resourceId identificador del recurso afectado
     * @param reportId   reporte asociado, si procede
     * @param incidentId incidencia asociada, si procede
     * @param details    datos de la acción, sin incorporar entidades o datos privados
     */
    record Fact(String action, String resource, UUID resourceId, UUID reportId, UUID incidentId,
            Map<String, String> details) {
    }
}
