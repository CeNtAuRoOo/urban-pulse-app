package es.grupo18.urbanpulse.urbancontext.config;

import org.springframework.context.annotation.Configuration;

/**
 * Spring Boot 4.1 autoconfigura el servidor gRPC a partir de los beans @Service
 * que extienden *ImplBase (p. ej. UrbanContextServiceImpl).
 * El puerto se configura en application.yml:
 *     spring.grpc.server.port=50051
 */
@Configuration
public class GrpcConfig {
}