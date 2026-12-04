package es.grupo18.urbanpulse.processing.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Hecho histórico de transición del expediente.
 *
 * @param id              identificador estable
 * @param incidentId      expediente
 * @param assignmentId    trabajo asociado
 * @param changedByUserId actor
 * @param fromStatus      estado anterior
 * @param toStatus        estado posterior
 * @param changedAt       instante de negocio
 * @param reason          motivo
 * @param resolutionNotes notas de resolución
 */
public record IncidentStatusChange(UUID id, UUID incidentId, UUID assignmentId, UUID changedByUserId, String fromStatus,
        String toStatus, Instant changedAt, String reason, String resolutionNotes) {
}
