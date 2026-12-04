package es.grupo18.urbanpulse.processing.api;

import java.net.URI;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.processing.service.CommentService;
import es.grupo18.urbanpulse.processing.service.CommentService.Comment;
import es.grupo18.urbanpulse.processing.service.CommentService.Draft;
import es.grupo18.urbanpulse.processing.service.CommentService.Notice;
import es.grupo18.urbanpulse.processing.service.WorkQueries.Facts;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.shared.web.MunicipalRequestBinding;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;
import static es.grupo18.urbanpulse.shared.web.MunicipalRequestBinding.requireParameters;

/** Colección municipal y proyección institucional del reporte. */
@RestController
@RequestMapping("/api/v1")
public class CommentController implements MunicipalRequestBinding {
    private final CommentService comments;
    private final HttpServletRequest request;

    /** Acceso a los comentarios de la petición. */
    CommentController(CommentService comments, HttpServletRequest request) {
        this.comments = comments;
        this.request = request;
    }

    /**
     * Crea un comentario inmutable.
     *
     * @param jwt   identidad autenticada
     * @param id    identificador del recurso solicitado
     * @param draft texto y visibilidad solicitados
     * @return comentario creado
     */
    @PostMapping("/incidents/{id}/comments")
    public ResponseEntity<Comment> post(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody Draft draft) {
        requireParameters(request);
        var result = comments.post(new Scope(subject(jwt), version(jwt), id), draft);
        return ResponseEntity.created(URI.create("/api/v1/incidents/" + id + "/comments/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Lee el hecho subordinado de la cabecera Location.
     *
     * @param jwt       identidad autenticada
     * @param id        identificador del recurso solicitado
     * @param commentId comentario de la ruta
     * @return recurso autorizado bajo su padre
     */
    @GetMapping("/incidents/{id}/comments/{commentId}")
    public ResponseEntity<Comment> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @PathVariable UUID commentId) {
        requireParameters(request);
        return ok(comments.detail(new Scope(subject(jwt), version(jwt), id), commentId));
    }

    /**
     * Página municipal en orden de creación.
     *
     * @param jwt      identidad autenticada
     * @param id       identificador del recurso solicitado
     * @param page     página solicitada desde uno
     * @param pageSize máximo de filas por página
     * @return colección autorizada
     */
    @GetMapping("/incidents/{id}/comments")
    public ResponseEntity<Facts<Comment>> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        requireParameters(request, "page", "pageSize");
        return ok(comments.list(new Scope(subject(jwt), version(jwt), id), page, pageSize));
    }

    /**
     * Página pública para un reporte validado y autorizado.
     *
     * @param jwt      identidad autenticada
     * @param id       identificador del recurso solicitado
     * @param page     página solicitada desde uno
     * @param pageSize máximo de filas por página
     * @return comunicaciones del reporte
     */
    @GetMapping("/reports/{id}/comments")
    public ResponseEntity<Facts<Notice>> notices(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        requireParameters(request, "page", "pageSize");
        return ok(comments.notices(subject(jwt), version(jwt), id, page, pageSize));
    }

    /** Respuesta privada paginada o individual. */
    private static <T> ResponseEntity<T> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
