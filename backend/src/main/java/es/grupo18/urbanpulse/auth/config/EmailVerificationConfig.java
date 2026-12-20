package es.grupo18.urbanpulse.auth.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import es.grupo18.urbanpulse.shared.mail.MailProperties;

/**
 * Registra las propiedades de verificación y envío de correos.
 */
@Configuration
@EnableConfigurationProperties({ EmailVerificationProperties.class, MailProperties.class })
public class EmailVerificationConfig {
}
