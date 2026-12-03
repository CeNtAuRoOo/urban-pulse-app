package es.grupo18.urbanpulse.audit.security;

import java.util.UUID;
import java.util.function.Function;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import es.grupo18.urbanpulse.audit.exception.ApiException;

/** Revalidación REST sin caché, reutilizando la primera decisión de la cadena. */
@Service
public class AuthorizationService {
    private final BackendIdentityClient backend;
    public AuthorizationService(BackendIdentityClient backend) { this.backend = backend; }
    public <T> T query(Authentication authentication, UUID report, Function<AuthorizedContext, T> operation) {
        if (!(authentication instanceof DelegatedAuthentication delegated))
            throw new ApiException(401, "UNAUTHORIZED", "Autenticación no válida.");
        AuthorizedContext before = delegated.getPrincipal();
        before.validate(report);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (report == null && !before.auditRead()) throw new ApiException(403, "FORBIDDEN", "Permisos insuficientes.");
            T result = operation.apply(before);
            AuthorizedContext after = backend.authorize(delegated.bearer(), report);
            if (!before.userId().equals(after.userId())) throw new BackendUnavailableException();
            if (report == null && !after.auditRead()) throw new ApiException(403, "FORBIDDEN", "Permisos insuficientes.");
            if (before.equals(after)) return result;
            before = after;
        }
        throw new ApiException(503, "AUTHORIZATION_CHANGED", "El contexto ha cambiado. Reintente la consulta.");
    }
}
