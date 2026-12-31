package es.grupo18.urbanpulse.audit.security;

import java.util.UUID;
import java.util.function.Function;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/** Revalidación REST sin caché, reutilizando la primera decisión de la cadena. */
@Service
public class AuthorizationService {
    private final BackendIdentityClient backend;
    private final OperationMetrics metrics;
    /**
     * Usa el mismo canal interno para revalidar cada lectura protegida.
     *
     * @param backend cliente del servicio responsable de la identidad
     * @param metrics coste de la consulta local y repeticiones por cambio de ámbito
     */
    public AuthorizationService(BackendIdentityClient backend, OperationMetrics metrics) {
        this.backend = backend;
        this.metrics = metrics;
    }
    /**
     * Compara la autorización obtenida al entrar con otra lectura tras la operación. Si el
     * mismo sujeto conserva permiso con un contexto distinto, descarta el resultado y repite
     * una sola vez. Una revocación impide devolver incluso un resultado ya calculado.
     *
     * @param <T> tipo del resultado autorizado
     * @param authentication autenticación delegada de esta petición
     * @param report reporte solicitado, o null para el permiso de auditoría general
     * @param operation lectura repetible y sin efectos externos que usa únicamente el contexto recibido
     * @return resultado calculado con dos decisiones coincidentes
     * @throws ApiException ante autenticación inválida, denegación, reporte oculto, fallo del canal
     *     o cambio reiterado de contexto (503 AUTHORIZATION_CHANGED)
     */
    public <T> T query(Authentication authentication, UUID report, Function<AuthorizedContext, T> operation) {
        if (!(authentication instanceof DelegatedAuthentication delegated))
            throw new ApiException(401, "UNAUTHORIZED", "Autenticación no válida.");
        AuthorizedContext before = delegated.getPrincipal();
        before.validate(report);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (report == null && !before.auditRead()) throw new ApiException(403, "FORBIDDEN", "Permisos insuficientes.");
            var context = before;
            T result = metrics.measure(report == null ? "audit_query" : "history_query", () -> operation.apply(context));
            AuthorizedContext after = backend.authorize(delegated.bearer(), report);
            if (!before.userId().equals(after.userId())) throw new BackendUnavailableException();
            if (report == null && !after.auditRead()) throw new ApiException(403, "FORBIDDEN", "Permisos insuficientes.");
            if (before.equals(after)) return result;
            metrics.increment("urbanpulse.audit.context.changes", "outcome", attempt == 0 ? "retry" : "rejected");
            before = after;
        }
        throw new ApiException(503, "AUTHORIZATION_CHANGED", "El contexto ha cambiado. Reintente la consulta.");
    }
}
