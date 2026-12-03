package es.grupo18.urbanpulse.audit.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import es.grupo18.urbanpulse.audit.exception.ProblemHandler;
import es.grupo18.urbanpulse.audit.security.BackendIdentityClient;
import es.grupo18.urbanpulse.audit.security.DelegatedAuthenticationFilter;

@Configuration
public class SecurityConfig {
    @Bean
    public SecurityFilterChain security(HttpSecurity http, BackendIdentityClient backend, ProblemHandler problems,
            @Value("${audit.allowed-origins}") List<String> origins) throws Exception {
        if (origins.isEmpty() || origins.stream()
                .anyMatch(o -> o.contains("*") || !(o.startsWith("http://") || o.startsWith("https://"))))
            throw new IllegalArgumentException("CORS exige orígenes HTTP explícitos.");
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowedMethods(List.of("GET", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        cors.setAllowCredentials(false);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return http.cors(c -> c.configurationSource(source))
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
