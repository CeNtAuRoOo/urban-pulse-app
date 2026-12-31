package es.grupo18.urbanpulse.shared.security;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Correlación HTTP efímera. No comparte identidad con los eventos ni con la transacción de escritura. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public final class RequestCorrelation extends OncePerRequestFilter {
    /** Cabecera del canal interno autenticado. */
    public static final String HEADER = "X-UrbanPulse-Request-Id";
    private static final String KEY = "requestId";
    private static final Logger log = LoggerFactory.getLogger(RequestCorrelation.class);

    /** {@return identificador del servidor, también en peticiones que se rechazan antes del controlador} */
    public static String id() {
        var current = MDC.get(KEY);
        return current != null ? current : UUID.randomUUID().toString();
    }

    /**
     * Solo se invoca tras verificar la clave técnica. Una cabecera ajena, repetida o mal formada nunca sustituye al
     * identificador local.
     *
     * @param request petición interna autenticada
     */
    public static void acceptDelegation(HttpServletRequest request) {
        var values = java.util.Collections.list(request.getHeaders(HEADER));
        if (values.size() == 1
                && values.getFirst().matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
            MDC.put(KEY, values.getFirst());
        }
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
        // Solo la plantilla elegida por MVC. Seguridad puede responder antes de resolver el controlador.
        Object mapping = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = mapping instanceof String path
                && (path.startsWith("/api/v1/") || path.startsWith("/internal/v1/")) ? path : "UNKNOWN";
        if (status < 400 && ("UNKNOWN".equals(route) || route.endsWith("/health")))
            return;
        var entry = status >= 500 ? log.atWarn() : status >= 400 ? log.atInfo() : log.atDebug();
        entry.addKeyValue("event", status >= 400 ? "HTTP_ERROR" : "HTTP_REQUEST").addKeyValue("route", route)
                .addKeyValue("status", status).addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000.0)
                .log("Petición HTTP finalizada");
    }
}
