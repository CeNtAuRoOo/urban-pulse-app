package es.grupo18.urbanpulse.audit.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Autenticación limitada a una petición. La representación textual nunca incluye la credencial. */
public final class DelegatedAuthentication extends AbstractAuthenticationToken {
    private final String bearer;
    private final AuthorizedContext context;
    public DelegatedAuthentication(String bearer, AuthorizedContext context) {
        super(List.of(new SimpleGrantedAuthority(context.history() != null ? "HISTORY_READ"
            : Boolean.TRUE.equals(context.auditRead()) ? "AUDIT_READ" : "AUTHENTICATED")));
        this.bearer = bearer; this.context = context; setAuthenticated(true);
    }
    @Override public Object getCredentials() { return bearer; }
    @Override public AuthorizedContext getPrincipal() { return context; }
    @Override public String getName() { return context.userId().toString(); }
    public String bearer() { return bearer; }
    @Override public String toString() { return "DelegatedAuthentication[credentials=PROTECTED]"; }
}
