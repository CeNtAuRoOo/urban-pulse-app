package es.grupo18.urbanpulse.auth.api;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

/** Decisión de lectura tras la validación técnica y de cuenta de la cadena interna. */
@RestController
public class ContextAccessController {

    /** Crea el controlador sin estado de sesión. La cadena interna autentica cada petición. */
    public ContextAccessController() {
    }

    /**
     * Identidad mínima que el dominio comunica al catálogo.
     *
     * @param userId sujeto vigente al que se vinculan los cursores de contexto
     */
    public record Reader(UUID userId) {
    }

    /**
     * Autoriza la lectura solicitada con el principal que ha revalidado el dominio.
     *
     * @param jwt credencial original del lector verificado
     * @return únicamente el sujeto, sin roles, correo ni datos de perfil
     */
    @GetMapping(value = "/internal/v1/context-access/me", produces = "application/json")
    public Reader me(@AuthenticationPrincipal Jwt jwt) {
        return new Reader(DatabaseJwtAuthenticationConverter.subject(jwt));
    }
}
