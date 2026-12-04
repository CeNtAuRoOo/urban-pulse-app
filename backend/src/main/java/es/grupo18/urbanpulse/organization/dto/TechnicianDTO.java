package es.grupo18.urbanpulse.organization.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Candidato técnico de un departamento.
 *
 * @param id           identificador estable
 * @param departmentId departamento
 * @param userId       cuenta del técnico
 * @param displayName  nombre público
 * @param roleCode     rol del episodio
 * @param joinedAt     instante de incorporación
 * @param leftAt       fin del episodio, si lo hubo
 * @param active       vigencia del catálogo o episodio
 * @param eligible     disponibilidad actual para recibir trabajo
 */
public record TechnicianDTO(UUID id, UUID departmentId, UUID userId, String displayName, String roleCode,
        Instant joinedAt, Instant leftAt, boolean active, boolean eligible) {
}
