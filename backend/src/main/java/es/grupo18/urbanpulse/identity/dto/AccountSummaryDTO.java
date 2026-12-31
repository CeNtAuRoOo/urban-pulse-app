package es.grupo18.urbanpulse.identity.dto;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;

/**
 * Fila del directorio administrativo. El correo y la fecha de alta se consultan en el detalle.
 *
 * @param id            identificador para consultar o administrar la cuenta
 * @param displayName   nombre público
 * @param emailVerified verificación del correo
 * @param active        estado de la cuenta
 * @param roles         roles globales, independientes del filtro por episodio departamental
 */
public record AccountSummaryDTO(UUID id, String displayName, boolean emailVerified, boolean active,
        Set<RoleCode> roles) {
    /**
     * Conserva una copia inmutable de los roles en orden estable de presentación.
     */
    public AccountSummaryDTO {
        roles = Collections.unmodifiableSet(new TreeSet<>(roles));
    }

    /**
     * Expone los roles globales de la cuenta sin desplegar su historial departamental.
     *
     * @param user cuenta cuyos roles se han cargado en conjunto para la página
     * @return identidad y estado de la cuenta
     */
    public static AccountSummaryDTO from(User user) {
        return new AccountSummaryDTO(user.getId(), user.getDisplayName(), user.isEmailVerified(), user.isActive(),
                user.globalRoles());
    }
}
