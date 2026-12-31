package es.grupo18.urbanpulse.attachment.api;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import es.grupo18.urbanpulse.attachment.dto.AttachmentDTO;
import es.grupo18.urbanpulse.attachment.service.AttachmentService;
import es.grupo18.urbanpulse.shared.error.ApiException;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;

/**
 * Cinco operaciones privadas anidadas; el servicio revalida la cuenta y visibilidad vigente.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/reports/{reportId}/attachments")
@PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
public class AttachmentController {

    private final AttachmentService service;

    /**
     * Adjunta una fotografía validada al reporte y devuelve su ubicación.
     *
     * @param multipart   partes del cuerpo, incluidas las repetidas
     * @param jwt         principal JWT real
     * @param reportId    padre visible
     * @param file        imagen JPEG/PNG
     * @param description descripción opcional
     * @return 201 con DTO y Location relativa al recurso anidado
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = "application/json;charset=UTF-8")
    public ResponseEntity<AttachmentDTO> attachPhoto(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestParam("file") MultipartFile file, @RequestParam(required = false) String description,
            MultipartHttpServletRequest multipart) {
        validateParts(multipart);
        var result = service.attachPhoto(subject(jwt), version(jwt), reportId, file, description);
        return ResponseEntity.created(URI.create("/api/v1/reports/" + reportId + "/attachments/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Lista las evidencias activas de un reporte visible.
     *
     * @param jwt      principal
     * @param reportId padre
     * @return metadatos activos sin paginación
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<List<AttachmentDTO>> getAttachments(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.getAttachments(subject(jwt), version(jwt), reportId));
    }

    /**
     * Consulta una evidencia activa perteneciente exactamente a ese padre.
     *
     * @param jwt          principal
     * @param reportId     padre
     * @param attachmentId evidencia
     * @return metadatos o 404
     */
    @GetMapping(value = "/{attachmentId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<AttachmentDTO> getAttachment(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @PathVariable UUID attachmentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.getAttachment(subject(jwt), version(jwt), reportId, attachmentId));
    }

    /**
     * Descarga el contenido autorizado con cabeceras privadas y nombre seguro.
     *
     * @param jwt          principal
     * @param reportId     padre
     * @param attachmentId evidencia
     * @return binario privado o 404
     */
    @GetMapping("/{attachmentId}/content")
    public ResponseEntity<byte[]> getAttachmentContent(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @PathVariable UUID attachmentId) {
        var content = service.getAttachmentContent(subject(jwt), version(jwt), reportId, attachmentId);
        return bytes(content);
    }

    /** Respuesta de descarga privada común a fotografías ciudadanas y técnicas. */
    static ResponseEntity<byte[]> bytes(es.grupo18.urbanpulse.attachment.service.AttachmentContent content) {
        return ResponseEntity
                .ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(content.contentType()))
                .contentLength(content.sizeBytes()).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition
                        .attachment().filename(content.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(content.data());
    }

    /**
     * Registra la baja lógica conservando el objeto y su trazabilidad.
     *
     * @param jwt          principal
     * @param reportId     padre
     * @param attachmentId evidencia
     * @return 204; repetir devuelve 404
     */
    @DeleteMapping("/{attachmentId}")
    public ResponseEntity<Void> deleteAttachment(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @PathVariable UUID attachmentId) {
        service.deleteAttachment(subject(jwt), version(jwt), reportId, attachmentId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** Una única foto y como máximo una descripción textual en el cuerpo. */
    static void validateParts(MultipartHttpServletRequest multipart) {
        if (multipart.getMultiFileMap().size() != 1 || multipart.getFiles("file").size() != 1
                || multipart.getParameterMap().entrySet().stream()
                        .anyMatch(e -> !e.getKey().equals("description") || e.getValue().length != 1)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "Parámetro o parte multipart no admitidos.");
        }
    }
}
