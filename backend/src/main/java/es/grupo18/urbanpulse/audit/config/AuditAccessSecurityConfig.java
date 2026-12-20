package es.grupo18.urbanpulse.audit.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;
import org.springframework.web.filter.OncePerRequestFilter;

import es.grupo18.urbanpulse.shared.error.ProblemDetailFactory;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;
import es.grupo18.urbanpulse.shared.security.RequestCorrelation;
import es.grupo18.urbanpulse.shared.security.RestAccessDeniedHandler;
import es.grupo18.urbanpulse.shared.security.RestAuthenticationEntryPoint;

/** Cadena acotada al contrato interno; reutiliza el decodificador y conversor JWT existentes. */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuditAccessSecurityConfig {
    /**
     * Exige una única clave técnica antes de admitir la correlación delegada o procesar el JWT.
     * La sonda de salud solo requiere la clave. Las consultas requieren además un usuario verificado.
     *
     * @param http cadena exclusiva del prefijo interno
     * @param converter validación de la cuenta en el dominio
     * @param entry respuesta de autenticación
     * @param denied respuesta de acceso denegado
     * @param problems errores del canal técnico
     * @param serviceKey secreto de servicio, vacío para responder 503
     * @return cadena sin sesión ni acceso CORS
     * @throws Exception si la configuración de seguridad es inválida
     */
    @Bean
    @Order(1)
    public SecurityFilterChain auditAccessSecurity(HttpSecurity http, DatabaseJwtAuthenticationConverter converter,
            RestAuthenticationEntryPoint entry, RestAccessDeniedHandler denied, ProblemDetailFactory problems,
            @Value("${AUDIT_SERVICE_KEY:}") String serviceKey) throws Exception {
        if (!serviceKey.isEmpty() && !serviceKey.matches("[!-~]{32,1024}"))
            throw new IllegalArgumentException("AUDIT_SERVICE_KEY debe contener entre 32 y 1024 caracteres ASCII visibles.");
        var technical = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws IOException, ServletException {
                response.setHeader("Cache-Control", "no-store");
                if (serviceKey.isEmpty()) {
                    problems.write(request, response, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                            "Interfaz interna no configurada.");
                    return;
                }
                var values = Collections.list(request.getHeaders("X-UrbanPulse-Service-Key"));
                if (values.size() != 1 || values.getFirst().length() > 1024
                        || !MessageDigest.isEqual(serviceKey.getBytes(StandardCharsets.UTF_8),
                                values.getFirst().getBytes(StandardCharsets.UTF_8))) {
                    problems.write(request, response, HttpStatus.FORBIDDEN, "SERVICE_FORBIDDEN",
                            "Consumidor no autorizado.");
                    return;
                }
                RequestCorrelation.acceptDelegation(request);
                chain.doFilter(request, response);
            }
        };
        return http.securityMatcher("/internal/v1/audit-access/**").cors(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).formLogin(c -> c.disable()).httpBasic(c -> c.disable())
                .logout(c -> c.disable()).addFilterBefore(technical, BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(
                        a -> a.requestMatchers(HttpMethod.GET, "/internal/v1/audit-access/health").permitAll()
                                .requestMatchers(HttpMethod.GET, "/internal/v1/audit-access/me",
                                        "/internal/v1/audit-access/reports/*/history-context")
                                .hasAuthority(DatabaseJwtAuthenticationConverter.EMAIL_VERIFIED).anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint(entry).accessDeniedHandler(denied))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(entry).accessDeniedHandler(denied)
                        .jwt(j -> j.jwtAuthenticationConverter(converter))
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                var handler = new AuthenticationEntryPointFailureHandler(entry);
                                handler.setRethrowAuthenticationServiceException(false);
                                filter.setAuthenticationFailureHandler(handler);
                                return filter;
                            }
                        }))
                .build();
    }
}
