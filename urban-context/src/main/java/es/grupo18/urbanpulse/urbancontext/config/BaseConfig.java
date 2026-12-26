package es.grupo18.urbanpulse.urbancontext.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Configuración base para transacciones y JPA en el microservicio de contexto urbano.
 */
@Configuration
@EnableTransactionManagement
public class BaseConfig {
}
