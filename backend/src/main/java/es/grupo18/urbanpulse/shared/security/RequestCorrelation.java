package es.grupo18.urbanpulse.shared.security;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Correlación HTTP efímera. No comparte identidad con los eventos ni con la transacción de escritura. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public final class RequestCorrelation extends OncePerRequestFilter {
    /** Cabecera del canal interno autenticado. */
    public static final String HEADER = "X-UrbanPulse-Request-Id";
    private static final String KEY = "requestId";

    /** {@return identificador del servidor, también en peticiones que se rechazan antes del controlador} */
    public static String id() {
        var current = MDC.get(KEY);
        return current != null ? current : UUID.randomUUID().toString();
    }

    /**
     * Solo se invoca tras verificar la clave técnica. Una cabecera ajena, repetida o mal formada
     * nunca sustituye al identificador local.
     *
     * @param request petición interna autenticada
     */
    public static void acceptDelegation(HttpServletRequest request) {
        var values = java.util.Collections.list(request.getHeaders(HEADER));
        if (values.size() == 1 && values.getFirst().matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
            MDC.put(KEY, values.getFirst());
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String previous = MDC.get(KEY);
        MDC.put(KEY, UUID.randomUUID().toString());
        try {
            chain.doFilter(request, response);
        } finally {
            if (response.getStatus() >= 400) {
                LoggerFactory.getLogger(RequestCorrelation.class).info("event=HTTP_ERROR status={} requestId={}",
                        response.getStatus(), id());
            }
            if (previous == null) MDC.remove(KEY);
            else MDC.put(KEY, previous);
        }
    }
}
