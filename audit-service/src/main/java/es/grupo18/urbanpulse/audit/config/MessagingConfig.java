package es.grupo18.urbanpulse.audit.config;

import java.util.List;

import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Topología provisionada por operaciones; el consumidor carece de permisos de declaración/publicación. */
@Configuration
public class MessagingConfig {
    // Dejar una referencia inicial sin fabricar duraciones ni esperar a la segunda incidencia.
    @Bean
    MeterBinder consumerMetrics() {
        return registry -> {
            registry.counter("urbanpulse.audit.retries");
            for (String reason : List.of("INVALID_EVENT", "WRONG_QUEUE", "EVENT_ID_CONFLICT",
                    "PERSISTENCE_RETRIES_EXHAUSTED", "CONSUMPTION_INTERRUPTED")) {
                registry.counter("urbanpulse.audit.quarantined", "reason", reason);
            }
            for (String outcome : List.of("inserted", "duplicate", "failure")) {
                registry.timer("urbanpulse.operation", "operation", "audit_persist", "outcome", outcome);
            }
        };
    }

    /**
     * Crea dos consumidores por versión con una entrega por adelantado. El ACK automático
     * requiere el retorno normal del manejador. Un error final se rechaza sin reencolar.
     *
     * @param connection conexión del consumidor sin permisos de configuración
     * @param startup habilita el arranque automático fuera de pruebas controladas
     * @return fábrica compartida por los receptores v1 y v2
     */
    @Bean
    public SimpleRabbitListenerContainerFactory auditListenerFactory(ConnectionFactory connection,
            @Value("${audit.messaging.auto-startup:true}") boolean startup) {
        var factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connection);
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setConcurrentConsumers(2);
        factory.setPrefetchCount(1);
        factory.setBatchSize(1);
        factory.setDefaultRequeueRejected(false);
        factory.setMissingQueuesFatal(false);
        factory.setAutoStartup(startup);
        factory.setErrorHandler(error -> {
            // El contenedor vuelve a lanzar el fallo original tras este callback. La cuarentena ya
            // registró el rechazo sin reencolado. Lanzarlo también aquí duplicaría el error en consola.
            if (error.getCause() instanceof AmqpRejectAndDontRequeueException) return;
            // El manejador predeterminado puede imprimir el Message completo: no lo usamos.
            LoggerFactory.getLogger(MessagingConfig.class).atError().addKeyValue("event", "AUDIT_DELIVERY_FAILED")
                    .addKeyValue("exceptionType", error.getClass().getSimpleName())
                    .log("Error del consumidor");
            throw new AmqpRejectAndDontRequeueException("AUDIT_DELIVERY_FAILED");
        });
        return factory;
    }
}
