package es.grupo18.urbanpulse.shared.observability;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import org.slf4j.LoggerFactory;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;

/** Límites de la consola y de la recogida operativa, comunes a los dos servidores. */
@Configuration(proxyBeanMethods = false)
public class OperationsConfiguration {
    private static final String SCRAPE = "/actuator/prometheus";

    /** Configuración sin estado compartida por los dos contextos de Spring. */
    public OperationsConfiguration() {
    }

    @Bean
    @Order(0)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain metricsSecurity(HttpSecurity http, @Value("${URBANPULSE_METRICS_TOKEN:}") String token)
            throws Exception {
        // Sin sesión, JWT, CORS ni delegación. La credencial no crea una identidad de aplicación.
        return http.securityMatcher(SCRAPE)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).cors(c -> c.disable()).logout(c -> c.disable())
                .httpBasic(c -> c.disable()).formLogin(c -> c.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.FORBIDDEN)))
                .authorizeHttpRequests(rules -> rules.requestMatchers(HttpMethod.GET, SCRAPE).access(
                        (authentication, context) -> new AuthorizationDecision(authorized(context.getRequest(), token)))
                        .anyRequest().denyAll())
                .build();
    }

    private static boolean authorized(HttpServletRequest request, String token) {
        var headers = Collections.list(request.getHeaders("Authorization"));
        return token.matches("[a-f0-9]{64}") && headers.size() == 1
                && MessageDigest.isEqual(("Scrape " + token).getBytes(StandardCharsets.US_ASCII),
                        headers.getFirst().getBytes(StandardCharsets.UTF_8));
    }

    @Bean
    MeterFilter excludeProbes() {
        return MeterFilter.deny(id -> {
            // La regla de distribución de Boot también coincide por prefijo con las peticiones
            // activas. Al comenzar aún no hay plantilla y se contarían las sondas y el propio scrape.
            if (id.getName().equals("http.server.requests.active"))
                return true;
            if (!id.getName().equals("http.server.requests"))
                return false;
            String uri = id.getTag("uri");
            return uri != null && (uri.startsWith("/actuator/") || uri.equals("/internal/v1/audit-access/health"));
        });
    }

    @Bean
    OperationMetrics operationMetrics(MeterRegistry registry) {
        return new OperationMetrics(registry);
    }

    @EventListener(ApplicationReadyEvent.class)
    void ready() {
        LoggerFactory.getLogger(getClass()).atInfo().addKeyValue("event", "SERVICE_READY").log("Servicio iniciado");
    }

    @EventListener(ContextClosedEvent.class)
    void shutdown() {
        LoggerFactory.getLogger(getClass()).atInfo().addKeyValue("event", "SERVICE_STOPPING")
                .log("Cierre del servicio");
    }
}
