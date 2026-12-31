package es.grupo18.urbanpulse.auth.dto;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import es.grupo18.urbanpulse.identity.model.RoleCode;

/**
 * Representa la respuesta de autenticación, incluyendo el token JWT y los datos públicos del usuario autenticado.
 *
 * @param accessToken token JWT de acceso
 * @param tokenType   tipo de autenticación utilizado (Bearer)
 * @param expiresIn   tiempo de validez del token en segundos
 * @param user        datos públicos del usuario autenticado
 */
public record TokenDTO(String accessToken, String tokenType, long expiresIn, SessionUser user) {
    /**
     * Identidad de sesión acotada. Los permisos se reevalúan en cada operación.
     *
     * @param id            identificación del sujeto
     * @param displayName   nombre público
     * @param emailVerified si se permite acceder a las operaciones que requieren verificación
     * @param roles         roles globales de la cuenta en el momento de autenticarse
     */
    public record SessionUser(UUID id, String displayName, boolean emailVerified, Set<RoleCode> roles) {
        /**
         * Conserva una copia inmutable de los roles en orden estable de presentación.
         */
        public SessionUser {
            roles = Collections.unmodifiableSet(new TreeSet<>(roles));
        }
    }

    /**
     * Devuelve una representación del DTO sin revelar el token de acceso.
     *
     * @return representación textual con los datos sensibles ocultos
     */
    @Override
    public String toString() {
        return "TokenDTO[REDACTED]";
    }
}
