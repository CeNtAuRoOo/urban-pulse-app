package es.grupo18.urbanpulse.audit.config;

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
            // El manejador predeterminado puede imprimir el Message completo: no lo usamos.
            LoggerFactory.getLogger(MessagingConfig.class).error("event=AUDIT_DELIVERY_FAILED exceptionType={}", error.getClass().getSimpleName());
            throw new AmqpRejectAndDontRequeueException("AUDIT_DELIVERY_FAILED");
        });
        return factory;
    }
}
