package es.grupo18.urbanpulse.organization.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Baja administrativa del permiso departamental.
 *
 * @param id           identificador estable
 * @param departmentId departamento
 * @param userId       titular
 * @param roleCode     permiso retirado
 * @param joinedAt     instante de incorporación
 * @param leftAt       fin del episodio, si lo hubo
 * @param endedBy      responsable de la baja
 */
public record EndedMembershipDTO(UUID id, UUID departmentId, UUID userId, String roleCode, Instant joinedAt,
        Instant leftAt, UUID endedBy) {
}
