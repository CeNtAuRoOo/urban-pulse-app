package es.grupo18.urbanpulse.attachment.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Metadatos de una fotografía técnica visible al personal autorizado.
 *
 * @param id           evidencia
 * @param assignmentId trabajo histórico
 * @param uploadedBy   autor de la fotografía
 * @param fileName     nombre saneado
 * @param contentType  tipo comprobado por el decodificador
 * @param sizeBytes    longitud recodificada
 * @param description  pie de foto opcional
 * @param createdAt    alta UTC
 */
public record WorkEvidence(UUID id, UUID assignmentId, UUID uploadedBy, String fileName, String contentType,
        long sizeBytes, String description, Instant createdAt) {
}
