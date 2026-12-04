package es.grupo18.urbanpulse.audit.model;

import java.time.Instant;
import es.grupo18.urbanpulse.audit.messaging.AuditMessage;

/** Modelo interno separado de los DTO HTTP. */
public record StoredEvent(AuditMessage content, Instant receivedAt) { }
