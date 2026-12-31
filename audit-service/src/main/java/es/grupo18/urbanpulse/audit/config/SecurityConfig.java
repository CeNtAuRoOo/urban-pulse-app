package es.grupo18.urbanpulse.audit.config;

import java.io.IOException;
import java.time.Clock;
import java.util.List;

import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.exception.ProblemHandler;
import es.grupo18.urbanpulse.audit.security.BackendIdentityClient;
import es.grupo18.urbanpulse.audit.security.DelegatedAuthenticationFilter;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.security.HttpOrigins;

/**
 * Protege las lecturas con autorización delegada y conserva la sonda local sin credenciales.
 */
@Configuration
public class SecurityConfig {
    @Bean
    MeterBinder authorizationMetrics() {
        return registry -> {
            registry.counter("urbanpulse.audit.context.changes", "outcome", "retry");
            registry.counter("urbanpulse.audit.context.changes", "outcome", "rejected");
        };
    }

    /**
     * Configura cursores exclusivos de las consultas de auditoría.
     *
     * @param secret clave de paginación propia de auditoría
     * @param json configuración JSON local
     * @return codificador de cursores sin acceso a las credenciales del dominio
     */
    @Bean
    public CursorCodec cursors(@Value("${audit.cursor-secret}") String secret, JsonMapper json) {
        return new CursorCodec(secret, Clock.systemUTC(), json, ApiException::badRequest);
    }

    /**
     * Admite las consultas GET según su autoridad y limita CORS a los orígenes válidos configurados.
     *
     * @param http configuración sin sesión del servicio
     * @param backend origen de identidad y autorización
     * @param problems problemas públicos de autenticación y permisos
     * @param origins orígenes permitidos para la API de lectura
     * @return cadena de filtros de auditoría
     * @throws Exception si se rechaza la configuración al iniciar el servicio
     */
    @Bean
    public SecurityFilterChain security(HttpSecurity http, BackendIdentityClient backend, ProblemHandler problems,
            @Value("${audit.allowed-origins}") List<String> origins) throws Exception {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(HttpOrigins.checked(origins));
        cors.setAllowedMethods(List.of("GET", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        cors.setAllowCredentials(false);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        var filter = new CorsFilter(source);
        filter.setCorsProcessor(new DefaultCorsProcessor() {
            @Override
            protected void rejectRequest(ServerHttpResponse response) throws IOException {
                problems.corsDenied(response);
            }
        });
        return http.cors(c -> c.disable()).addFilterAt(filter, CorsFilter.class)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).formLogin(c -> c.disable()).httpBasic(c -> c.disable())
                .logout(c -> c.disable())
                .addFilterBefore(new DelegatedAuthenticationFilter(backend, problems),
                        AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**")
                        .permitAll().requestMatchers(HttpMethod.GET, "/api/v1/reports/*/history")
                        .hasAuthority("HISTORY_READ")
                        .requestMatchers(HttpMethod.GET, "/api/v1/audit-events", "/api/v1/audit-events/*",
                                "/api/v1/audit-statistics")
                        .hasAuthority("AUDIT_READ").anyRequest().denyAll())
                .exceptionHandling(
                        e -> e.authenticationEntryPoint(problems::authentication).accessDeniedHandler(problems::denied))
                .build();
    }
}
