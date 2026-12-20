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

/** Sondas independientes de lectura, escritura y consumidores activos. Ninguna inserta eventos. */
@Configuration
public class HealthConfig {
    /**
     * Comprueba la capacidad de abrir la tabla para lectura sin devolver eventos.
     *
     * @param jdbc cliente de ejecución
     * @return indicador de acceso al registro
     */
    @Bean
    public HealthIndicator auditDatabase(@Qualifier("auditJdbc") NamedParameterJdbcTemplate jdbc) {
        return () -> check(jdbc, "SELECT id FROM audit_events LIMIT 0");
    }
    /**
     * Comprueba permiso de inserción y modo de la conexión, sin escribir un evento de prueba.
     *
     * @param jdbc cliente de ejecución con los privilegios de la ingesta
     * @return indicador de condiciones mínimas de escritura
     */
    @Bean
    public HealthIndicator auditWrite(@Qualifier("auditJdbc") NamedParameterJdbcTemplate jdbc) {
        return () -> {
            try {
                Boolean writable = jdbc.queryForObject("""
                        SELECT has_table_privilege(current_user, 'public.audit_events', 'INSERT')
                           AND NOT current_setting('transaction_read_only')::boolean
                        """, Map.of(), Boolean.class);
                return Boolean.TRUE.equals(writable) ? Health.up().build() : Health.down().build();
            } catch (RuntimeException ex) {
                return Health.down().build();
            }
        };
    }

    /**
     * Comprueba la dependencia de autorización que emplean las consultas.
     *
     * @param backend canal de identidad
     * @return indicador independiente de la capacidad de ingesta
     */
    @Bean
    public HealthIndicator backendIdentity(BackendIdentityClient backend) {
        return () -> backend.available() ? Health.up().build() : Health.down().build();
    }
    /**
     * Exige al menos un consumidor activo para cada versión admitida.
     *
     * @param registry contenedores de escucha del proceso
     * @return indicador local de actividad de las dos colas
     */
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
