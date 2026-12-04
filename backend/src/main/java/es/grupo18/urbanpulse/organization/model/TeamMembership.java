package es.grupo18.urbanpulse.organization.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Episodio de adscripción a un equipo municipal.
 *
 * @param id                     identificador estable
 * @param departmentId           departamento
 * @param teamId                 equipo
 * @param departmentMembershipId episodio técnico concreto
 * @param userId                 cuenta del técnico
 * @param displayName            nombre público
 * @param roleCode               rol del episodio
 * @param joinedAt               instante de incorporación
 * @param leftAt                 fin del episodio, si lo hubo
 * @param active                 vigencia del catálogo o episodio
 * @param eligible               disponibilidad actual para recibir trabajo
 */
public record TeamMembership(UUID id, UUID departmentId, UUID teamId, UUID departmentMembershipId, UUID userId,
        String displayName, String roleCode, Instant joinedAt, Instant leftAt, boolean active, boolean eligible) {
}
