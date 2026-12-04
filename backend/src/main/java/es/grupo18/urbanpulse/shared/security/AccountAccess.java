package es.grupo18.urbanpulse.shared.security;

import java.util.UUID;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;

/** Comprobación de sesión dentro de la transacción del recurso protegido. */
public final class AccountAccess {
    private AccountAccess() {
    }

    /**
     * Revalida la cuenta y, en escrituras, coordina su bloqueo con identidad.
     *
     * @param users        repositorio de seguridad
     * @param id           sujeto autenticado
     * @param tokenVersion versión vigente del JWT
     * @param writing      si se debe bloquear el usuario
     * @return usuario activo, verificado y con roles cargados
     * @throws ApiException 401 por cuenta/token inválido; 403 sin verificar
     */
    public static User account(UserRepository users, UUID id, long tokenVersion, boolean writing) {
        if (id == null)
            throw ApiException.unauthorized();
        User user = (writing ? users.findForEmailVerification(id) : users.findUserWithRolesById(id))
                .orElseThrow(ApiException::unauthorized);
        if (!user.isActive() || user.getTokenVersion() != tokenVersion
                || !user.globalRoles().contains(RoleCode.CITIZEN))
            throw ApiException.unauthorized();
        if (!user.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED", "Debes verificar tu correo.");
        }
        return user;
    }

}
