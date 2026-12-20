package es.grupo18.urbanpulse.audit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/** Proceso independiente; no importa módulos del backend. */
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
