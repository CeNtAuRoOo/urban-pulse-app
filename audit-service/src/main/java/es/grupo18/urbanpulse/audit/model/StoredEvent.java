package es.grupo18.urbanpulse.audit.model;

import java.time.Instant;
import es.grupo18.urbanpulse.audit.messaging.AuditMessage;

/**
 * Hecho ya persistido con la marca de su primera recepción.
 *
 * @param content campos del mensaje que participan en la detección de colisiones
 * @param receivedAt instante de entrada local, ajeno a la igualdad del mensaje
 */
public record StoredEvent(AuditMessage content, Instant receivedAt) { }
