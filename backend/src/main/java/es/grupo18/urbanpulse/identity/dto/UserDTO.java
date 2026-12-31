package es.grupo18.urbanpulse.identity.dto;

import java.time.Instant;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;

/**
 * Detalle de la cuenta para su titular o administración. Los episodios se consultan por separado.
 *
 * @param id            identificador de cuenta
 * @param displayName   nombre público
 * @param email         correo de la cuenta
 * @param emailVerified estado de verificación del correo
 * @param active        estado de la cuenta
 * @param createdAt     alta de la cuenta
 * @param roles         roles globales de la cuenta
 */
public record UserDTO(UUID id, String displayName, String email, boolean emailVerified, boolean active,
        Instant createdAt, Set<RoleCode> roles) {
    /**
     * Conserva una copia inmutable de los roles en orden estable de presentación.
     */
    public UserDTO {
        roles = Collections.unmodifiableSet(new TreeSet<>(roles));
    }

    /**
     * Convierte el detalle de cuenta sin desplegar su historial de pertenencias.
     *
     * @param user cuenta y roles de la misma transacción
     * @return detalle sin credenciales ni historial de actividad
     */
    public static UserDTO from(User user) {
        return new UserDTO(user.getId(), user.getDisplayName(), user.getEmail(), user.isEmailVerified(),
                user.isActive(), user.getCreatedAt(), user.globalRoles());
    }
}
