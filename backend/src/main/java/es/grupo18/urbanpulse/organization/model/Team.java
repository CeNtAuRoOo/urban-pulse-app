package es.grupo18.urbanpulse.organization.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Equipo estable y disponibilidad calculada en la misma instantánea.
 *
 * @param id           identificador estable
 * @param departmentId departamento
 * @param name         nombre municipal
 * @param code         código de catálogo
 * @param description  descripción opcional
 * @param active       vigencia del catálogo o episodio
 * @param createdAt    alta
 * @param updatedAt    última edición
 * @param version      versión de edición
 * @param eligible     disponibilidad actual para recibir trabajo
 */
public record Team(UUID id, UUID departmentId, String name, String code, String description, boolean active,
        Instant createdAt, Instant updatedAt, long version, boolean eligible) {
}
