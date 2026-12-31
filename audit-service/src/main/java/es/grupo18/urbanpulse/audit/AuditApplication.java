package es.grupo18.urbanpulse.audit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Import;

import es.grupo18.urbanpulse.shared.observability.OperationsConfiguration;

/** Proceso independiente; no importa módulos del backend. */
@Import(OperationsConfiguration.class)
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class AuditApplication {
    /**
     * Arranca el lector HTTP y los consumidores de ambas versiones.
     *
     * @param args opciones de Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(AuditApplication.class, args);
    }
}
