package es.grupo18.urbanpulse.audit.config;

import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import es.grupo18.urbanpulse.audit.security.BackendIdentityClient;

@Configuration
public class HealthConfig {
    @Bean
    public HealthIndicator auditDatabase(@Qualifier("auditJdbc") NamedParameterJdbcTemplate jdbc) {
        return () -> check(jdbc, "SELECT id FROM audit_events LIMIT 0");
    }
    @Bean
    public HealthIndicator backendIdentity(BackendIdentityClient backend) {
        return () -> backend.available() ? Health.up().build() : Health.down().build();
    }
    @Bean
    public HealthIndicator consumer(RabbitListenerEndpointRegistry registry) {
        return () -> {
            for (String id : java.util.List.of("auditConsumer", "auditConsumerV2")) {
                if (!(registry.getListenerContainer(id) instanceof SimpleMessageListenerContainer listener)
                        || !listener.isRunning() || listener.getActiveConsumerCount() == 0) {
                    return Health.down().build();
                }
            }
            return Health.up().build();
        };
    }
    private Health check(NamedParameterJdbcTemplate jdbc, String query) {
        try { jdbc.queryForList(query, Map.of()); return Health.up().build(); }
        catch (RuntimeException ex) { return Health.down().build(); }
    }
}
