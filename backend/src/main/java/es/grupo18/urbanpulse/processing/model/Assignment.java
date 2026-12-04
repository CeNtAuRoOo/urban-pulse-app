package es.grupo18.urbanpulse.processing.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Identidad e historial de un trabajo municipal.
 *
 * @param id                     identificador estable
 * @param incidentId             expediente
 * @param departmentId           departamento
 * @param teamId                 destinatario colectivo
 * @param departmentMembershipId destinatario individual
 * @param assignedBy             responsable de la asignación
 * @param reason                 motivo de asignación
 * @param assignedAt             asignación
 * @param acceptedBy             técnico que aceptó
 * @param acceptedAt             aceptación
 * @param endedBy                responsable del fin
 * @param endedAt                fin del trabajo
 * @param outcome                resultado final
 * @param endReason              motivo de retirada o sustitución
 */
public record Assignment(UUID id, UUID incidentId, UUID departmentId, UUID teamId, UUID departmentMembershipId,
        UUID assignedBy, String reason, Instant assignedAt, UUID acceptedBy, Instant acceptedAt, UUID endedBy,
        Instant endedAt, String outcome, String endReason) {
}
