package es.grupo18.urbanpulse.audit.security;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Correlación HTTP efímera. No comparte identidad con los eventos ni con la
 * transacción de escritura.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public final class RequestCorrelation extends OncePerRequestFilter {
    /** Cabecera del canal interno autenticado. */
    public static final String HEADER = "X-UrbanPulse-Request-Id";
    private static final String KEY = "requestId";
    private static final Logger log = LoggerFactory.getLogger(RequestCorrelation.class);

    /**
     * {@return identificador del servidor, también en peticiones que se rechazan
     * antes del controlador}
     */
    public static String id() {
        var current = MDC.get(KEY);
        return current != null ? current : UUID.randomUUID().toString();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String previous = MDC.get(KEY);
        MDC.put(KEY, UUID.randomUUID().toString());
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            try {
                record(request, response.getStatus(), start);
            } finally {
                if (previous == null)
                    MDC.remove(KEY);
                else
                    MDC.put(KEY, previous);
            }
        }
    }

    private static void record(HttpServletRequest request, int status, long start) {
        if (status < 400 && !log.isDebugEnabled())
            return;
        // Solo la plantilla elegida por MVC. Seguridad puede responder antes de
        // resolver el controlador.
        Object mapping = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = mapping instanceof String path && (path.startsWith("/api/v1/")
                || path.startsWith("/internal/v1/")) ? path : "UNKNOWN";
        if (status < 400 && ("UNKNOWN".equals(route) || route.endsWith("/health")))
            return;
        var entry = status >= 500 ? log.atWarn() : status >= 400 ? log.atInfo() : log.atDebug();
        entry.addKeyValue("event", status >= 400 ? "HTTP_ERROR" : "HTTP_REQUEST")
                .addKeyValue("route", route).addKeyValue("status", status)
                .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000.0)
                .log("Petición HTTP finalizada");
    }
}
