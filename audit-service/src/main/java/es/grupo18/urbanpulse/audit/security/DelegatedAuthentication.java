package es.grupo18.urbanpulse.audit.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * Autenticación limitada a una petición. La representación textual nunca
 * incluye la credencial.
 */
public final class DelegatedAuthentication extends AbstractAuthenticationToken {
    /**
     * Credencial efímera que se reenvía solo al origen de confianza durante la
     * petición.
     */
    private final String bearer;
    /**
     * Primera decisión de autorización de esta petición.
     */
    private final AuthorizedContext context;

    /**
     * Asigna una autoridad funcional según el contexto que ha entregado el dominio.
     *
     * @param bearer  credencial del solicitante que se volverá a validar
     * @param context decisión vigente ya verificada por el cliente interno
     */
    public DelegatedAuthentication(String bearer, AuthorizedContext context) {
        super(List.of(new SimpleGrantedAuthority(context.history() != null ? "HISTORY_READ"
                : Boolean.TRUE.equals(context.auditRead()) ? "AUDIT_READ" : "AUTHENTICATED")));
        this.bearer = bearer;
        this.context = context;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return bearer;
    }

    @Override
    public AuthorizedContext getPrincipal() {
        return context;
    }

    @Override
    public String getName() {
        return context.userId().toString();
    }

    /**
     * {@return credencial para revalidar contra el dominio, excluida de
     * diagnósticos}
     */
    public String bearer() {
        return bearer;
    }

    @Override
    public String toString() {
        return "DelegatedAuthentication[credentials=PROTECTED]";
    }
}
