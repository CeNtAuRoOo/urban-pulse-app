package es.grupo18.urbanpulse.attachment.api;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

import es.grupo18.urbanpulse.attachment.dto.WorkEvidence;
import es.grupo18.urbanpulse.attachment.service.WorkEvidenceService;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;

/** Evidencias del trabajo identificado por expediente y asignación. */
@RestController
@RequestMapping("/api/v1/incidents/{incidentId}/assignments/{assignmentId}/attachments")
public class WorkEvidenceController {
    private final WorkEvidenceService service;

    /** Vincula el servicio de archivos privados. */
    WorkEvidenceController(WorkEvidenceService service) {
        this.service = service;
    }

    /** Comprueba el ámbito que el servicio debe revalidar. */
    private Scope scope(Jwt jwt, UUID incidentId) {
        return new Scope(subject(jwt), version(jwt), incidentId);
    }

    /**
     * Sube un archivo y devuelve su localización subordinada.
     *
     * @param jwt          identidad autenticada
     * @param incidentId   expediente de la ruta
     * @param assignmentId asignación de la ruta
     * @param file         archivo multipart
     * @param description  pie opcional de foto
     * @param multipart    partes recibidas
     * @return metadatos de la fotografía confirmada
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = "application/json;charset=UTF-8")
    public ResponseEntity<WorkEvidence> upload(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String description, MultipartHttpServletRequest multipart) {
        var scope = scope(jwt, incidentId);
        AttachmentController.validateParts(multipart);
        var result = service.upload(scope, assignmentId, file, description);
        return ResponseEntity.created(URI.create(
                "/api/v1/incidents/" + incidentId + "/assignments/" + assignmentId + "/attachments/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Consulta los metadatos de las fotografías activas.
     *
     * @param jwt          identidad autenticada
     * @param incidentId   expediente de la ruta
     * @param assignmentId asignación de la ruta
     * @return colección autorizada
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<List<WorkEvidence>> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.list(scope(jwt, incidentId), assignmentId));
    }

    /**
     * Consulta una evidencia del trabajo.
     *
     * @param jwt          identidad autenticada
     * @param incidentId   expediente de la ruta
     * @param assignmentId asignación de la ruta
     * @param attachmentId fotografía de la ruta
     * @return recurso autorizado bajo su padre
     */
    @GetMapping(value = "/{attachmentId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<WorkEvidence> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @PathVariable UUID attachmentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.detail(scope(jwt, incidentId), assignmentId, attachmentId));
    }

    /**
     * Descarga privada con comprobación posterior al acceso al almacén.
     *
     * @param jwt          credencial autenticada
     * @param incidentId   expediente de la ruta
     * @param assignmentId trabajo de la ruta
     * @param attachmentId evidencia solicitada
     * @return bytes saneados y cabeceras de descarga
     */
    @GetMapping("/{attachmentId}/content")
    public ResponseEntity<byte[]> content(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @PathVariable UUID attachmentId) {
        return AttachmentController.bytes(service.content(scope(jwt, incidentId), assignmentId, attachmentId));
    }

    /**
     * Finaliza la evidencia sin eliminar el objeto.
     *
     * @param jwt          identidad autenticada
     * @param incidentId   expediente de la ruta
     * @param assignmentId asignación de la ruta
     * @param attachmentId fotografía de la ruta
     * @return respuesta de baja lógica
     */
    @DeleteMapping("/{attachmentId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @PathVariable UUID attachmentId) {
        service.delete(scope(jwt, incidentId), assignmentId, attachmentId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
