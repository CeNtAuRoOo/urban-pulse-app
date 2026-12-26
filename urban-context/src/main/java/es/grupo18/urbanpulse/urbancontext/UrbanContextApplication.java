package es.grupo18.urbanpulse.urbancontext;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * UrbanContext Application
 *
 * Microservicio independiente para gestión de contexto urbano con datos espaciales,
 * conjuntos de datos y observaciones meteorológicas.
 *
 * DD-005: Microservicio de contexto urbano
 */
@SpringBootApplication
public class UrbanContextApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(UrbanContextApplication.class, args);
        
        System.out.println("=== DD-005 - Urban Context Spring Boot ===");
        System.out.println("Iniciando microservicio con:");
        System.out.println("  - JPA + PostGIS (EPSG:4326 ↔ 25830)");
        System.out.println("  - REST API endpoints activos");
        System.out.println("  - gRPC implementation en construcción...");
        
        // Verificar que repositorios estén creados
        ConfigurableApplicationContext ctx = context;
        System.gc(); // Limpiar cache antes de salir
    }
}
