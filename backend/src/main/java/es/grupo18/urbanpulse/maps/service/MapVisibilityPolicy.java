package es.grupo18.urbanpulse.maps.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Revalida la cuenta y sus roles globales en la instantánea de lectura del mapa.
 */
@Component
@RequiredArgsConstructor
public class MapVisibilityPolicy {

    private final UserRepository users;

    /**
     * Determina el ámbito global. La consulta espacial resuelve coordinación y titularidad por expediente.
     *
     * @param actor        sujeto del JWT
     * @param tokenVersion versión de seguridad presentada
     * @return cuenta vigente y alcance global de la consulta
     * @throws ApiException por credenciales revocadas, cuenta inactiva o correo pendiente
     */
    public Access authorize(UUID actor, long tokenVersion) {
        var rows = users.findSecurityState(actor);
        if (rows.isEmpty() || !rows.getFirst().getActive() || rows.getFirst().getTokenVersion() != tokenVersion
                || rows.stream().noneMatch(r -> r.getRoleCode() == RoleCode.CITIZEN)) {
            throw ApiException.unauthorized();
        }
        if (!rows.getFirst().getEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED", "Debes verificar tu correo.");
        }
        return new Access(actor,
                rows.stream().anyMatch(r -> r.getRoleCode() == RoleCode.OPERATOR || r.getRoleCode() == RoleCode.ADMIN));
    }

    /**
     * Ámbito de consulta antes de evaluar los permisos de cada expediente.
     *
     * @param actor  identidad persistida
     * @param global rol OPERATOR o ADMIN vigente
     */
    public record Access(UUID actor, boolean global) {
    }
}
