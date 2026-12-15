package es.grupo18.urbanpulse.audit.outbox;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Puerto de registro local: requiere la transacción que confirma el hecho de negocio. */
public interface AuditRecorder {
    /** Sujeto ya validado por el conversor de seguridad; las tareas internas no tienen usuario. */
    default UUID currentActor() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
                && auth.isAuthenticated() ? UUID.fromString(auth.getName()) : null;
    }

    /** Registra un hecho confirmado por esta transacción; devuelve su UUID estable. */
    UUID record(String action, String resource, UUID resourceId, UUID actor,
            UUID reportId, UUID incidentId, Instant occurredAt, Map<String, String> details);
}
