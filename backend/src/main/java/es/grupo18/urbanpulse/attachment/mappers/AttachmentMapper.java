package es.grupo18.urbanpulse.attachment.mappers;

import java.util.UUID;

import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.attachment.dto.AttachmentDTO;
import es.grupo18.urbanpulse.attachment.model.Attachment;

/** Proyección pública sin claves de almacenamiento ni entidades JPA. */
@Component
public class AttachmentMapper {

    /**
     * Proyecta exclusivamente los campos públicos de una evidencia autorizada.
     *
     * @param attachment entidad con relaciones accesibles
     * @param reporterId informante visible o null si solo existe lectura por coordinación o ejecución
     * @return nombre neutro si se oculta al informante. Solo se identifica al autor si es el titular visible
     */
    public AttachmentDTO toDTO(Attachment attachment, UUID reporterId) {
        String name = reporterId == null ? switch (attachment.getContentType()) {
            case IMAGE_JPEG -> "evidencia.jpg";
            case IMAGE_PNG -> "evidencia.png";
        } : attachment.getOriginalFilename();
        return new AttachmentDTO(attachment.getId(), attachment.getReportId(), name,
                attachment.getContentType().getMimeType(), attachment.getSizeBytes(),
                attachment.getUser().getId().equals(reporterId) ? reporterId : null, attachment.getCreatedAt(),
                attachment.getDescription());
    }
}
