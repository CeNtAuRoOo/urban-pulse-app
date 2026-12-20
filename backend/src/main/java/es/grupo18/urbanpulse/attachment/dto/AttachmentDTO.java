package es.grupo18.urbanpulse.attachment.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Representa los datos de una evidencia fotográfica autorizados para una respuesta concreta de la API.
 *
 * No expone la clave interna de almacenamiento ni URLs del bucket privado.
 *
 * @param id               identificador único de la evidencia
 * @param reportId         identificador del reporte asociado
 * @param originalFilename nombre saneado o neutro según el derecho a identificar al informante
 * @param contentType      tipo MIME de la fotografía
 * @param sizeBytes        tamaño del archivo en bytes
 * @param uploadedBy       UUID del informante si es visible y subió la fotografía. Null en los demás casos
 * @param createdAt        fecha de creación de la evidencia
 * @param description      descripción opcional; se serializa null si está ausente
 */
public record AttachmentDTO(UUID id, UUID reportId, String originalFilename, String contentType, long sizeBytes,
        UUID uploadedBy, Instant createdAt, String description) {
}
