package es.grupo18.urbanpulse.audit.security;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.exception.ProblemHandler;

/**
 * Primera lectura combinada de identidad/contexto en la cadena, no en cada
 * controlador.
 */
public class DelegatedAuthenticationFilter extends OncePerRequestFilter {
    private final BackendIdentityClient backend;
    private final ProblemHandler problems;

    /**
     * Comprueba la credencial contra el dominio antes de entrar al controlador.
     *
     * @param backend  único servicio al que se puede remitir la credencial
     * @param problems emisor de errores saneados de autorización
     */
    public DelegatedAuthenticationFilter(BackendIdentityClient backend, ProblemHandler problems) {
        this.backend = backend;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/") || request.getMethod().equals("OPTIONS");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            var headers = Collections.list(request.getHeaders("Authorization"));
            if (headers.size() != 1 || headers.getFirst().length() > 8192
                    || !headers.getFirst().matches("(?i)Bearer [A-Za-z0-9._~+/-]+=*"))
                throw new ApiException(401, "UNAUTHORIZED", "Autenticación no válida.");
            String token = headers.getFirst().substring(7);
            UUID report = null;
            String path = request.getRequestURI();
            if (path.matches("/api/v1/reports/[^/]+/history")) {
                String raw = path.substring("/api/v1/reports/".length(), path.length() - "/history".length());
                try {
                    report = UUID.fromString(raw);
                    if (!report.toString().equalsIgnoreCase(raw))
                        throw ApiException.badRequest();
                } catch (IllegalArgumentException ex) {
                    throw ApiException.badRequest();
                }
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new DelegatedAuthentication(token, backend.authorize(token, report)));
            SecurityContextHolder.setContext(context);
            chain.doFilter(request, response);
        } catch (ApiException ex) {
            problems.write(request, response, ex.status(), ex.code(), ex.getMessage());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
