package es.grupo18.urbanpulse.shared.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

import es.grupo18.urbanpulse.shared.error.ProblemDetailFactory;
import es.grupo18.urbanpulse.shared.security.CachedBodyRequest;

/** Limita las escrituras generales antes del conversor Bearer, sin interferir con las cuotas de identidad. */
public final class JsonBodyLimitFilter extends OncePerRequestFilter {
    private final ProblemDetailFactory problems;

    /**
     * Permite rechazar escrituras demasiado grandes antes de deserializarlas.
     *
     * @param problems emisor de problemas para solicitudes que no llegarán al controlador
     */
    public JsonBodyLimitFilter(ProblemDetailFactory problems) {
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !JsonBodyLimits.GENERAL.applies(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        var body = JsonBodyLimits.GENERAL.read(request, response, problems);
        if (body != null)
            chain.doFilter(new CachedBodyRequest(request, body), response);
    }
}
