package es.grupo18.urbanpulse.processing.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportAccess;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.time.BusinessTime;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

/** Comentarios inmutables y comunicaciones institucionales desde la asociación del reporte. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CommentService {
    private final MunicipalContext context;
    private final IncidentAccess accounts;
    private final ReportAccess reports;
    private final IncidentRepository incidents;
    private final JdbcClient sql;
    private final Clock clock;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    private final CursorCodec cursors;

    /** Visibilidad fijada al publicar. */
    public enum Visibility {
        /** Comunicación institucional a titulares validados. */
        PUBLIC,
        /** Colaboración del personal municipal. */
        INTERNAL
    }

    /**
     * Contenido que el cliente puede aportar.
     *
     * @param body       texto plano normalizado
     * @param visibility visibilidad institucional o interna
     */
    public record Draft(String body, Visibility visibility) {
        /**
         * Una propiedad ajena invalida la estructura antes de autorizar la escritura.
         *
         * @param name  propiedad recibida
         * @param value valor descartado
         */
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException("Campo de comentario no admitido.");
        }
    }

    /**
     * Comentario municipal con el identificador de su autor.
     *
     * @param id         identificador del recurso solicitado
     * @param incidentId expediente de la ruta
     * @param authorId   identificador del autor municipal
     * @param body       texto plano normalizado
     * @param visibility visibilidad institucional o interna
     * @param createdAt  instante de publicación
     */
    public record Comment(UUID id, UUID incidentId, UUID authorId, String body, Visibility visibility,
            Instant createdAt) {
    }

    /**
     * Comunicación sin identificadores del personal municipal.
     *
     * @param id        identificador del recurso solicitado
     * @param body      texto plano normalizado
     * @param createdAt instante de publicación
     */
    public record Notice(UUID id, String body, Instant createdAt) {
    }

    /**
     * Publica un comentario independiente de la versión del expediente.
     *
     * @param scope sesión y expediente
     * @param draft texto y visibilidad solicitados
     * @return comentario creado
     */
    @Transactional
    public Comment post(Scope scope, Draft draft) {
        var access = context.open(scope, true);
        if (draft.visibility() == null)
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "Falta la visibilidad.");
        if (draft.visibility() == Visibility.PUBLIC && (!access.readsHistory() || context.ownReport(scope)))
            throw forbidden();
        if (access.parent().getStatus() == IncidentStatus.CLOSED
                || draft.visibility() == Visibility.PUBLIC && access.parent().getValidatedReportCount() == 0)
            throw new ApiException(HttpStatus.CONFLICT, "COMMENT_STATE", "El estado impide publicar el comentario.");
        if (draft.body() != null && draft.body().codePoints().anyMatch(Character::isISOControl))
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "Texto con controles.");
        String body = BusinessText.required(draft.body(), 1, 4000);
        Instant at = BusinessTime.after(clock.instant(),
                incidents.latestActorActivity(scope.incident(), scope.actor()));
        var comment = sql.sql("""
                insert into incident_comments(incident_id,author_id,visibility,body,created_at)
                values(?,?,?,?,?) returning *
                """).params(scope.incident(), scope.actor(), draft.visibility().name(), body, Timestamp.from(at))
                .query(Comment.class).single();
        recorder.record("COMMENT_CREATED", "COMMENT", comment.id(), scope.actor(), null, scope.incident(), at,
                java.util.Map.of("visibility", draft.visibility().name()));
        return comment;
    }

    /**
     * Obtiene un hecho de este expediente.
     *
     * @param scope sesión y expediente
     * @param id    identificador del recurso solicitado
     * @return recurso autorizado bajo su padre
     */
    public Comment detail(Scope scope, UUID id) {
        context.open(scope, false);
        return sql.sql("select * from incident_comments where incident_id=? and id=?").params(scope.incident(), id)
                .query(Comment.class).optional().orElseThrow(
                        () -> new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comentario no encontrado."));
    }

    /**
     * Consulta los comentarios municipales en orden cronológico.
     *
     * @param scope  sesión y expediente
     * @param cursor continuación opaca de esta colección
     * @param size   máximo de filas por página
     * @return colección autorizada
     */
    public CursorPage<Comment> list(Scope scope, String cursor, int size) {
        context.open(scope, false);
        var window = cursors.open(cursor, size, "incidents/comments/createdAt:asc,id:asc", scope.actor(),
                scope.incident());
        return page(scope.incident(), null, window, Comment.class, comment -> comment.createdAt(),
                comment -> comment.id());
    }

    /**
     * Recupera únicamente comunicaciones posteriores a la asociación actual.
     *
     * @param actor  sujeto autenticado
     * @param token  versión de seguridad
     * @param id     identificador del recurso solicitado
     * @param cursor continuación opaca de esta colección
     * @param size   máximo de filas por página
     * @return comunicaciones del reporte
     */
    public CursorPage<Notice> notices(UUID actor, long token, UUID id, String cursor, int size) {
        var report = reports.visible(accounts.account(actor, token, false), id, false);
        if (report.getStatus() != ReportStatus.VALIDATED)
            throw forbidden();
        UUID parent = report.getIncident().getId();
        var window = cursors.open(cursor, size, "reports/comments/createdAt:asc,id:asc", actor, id, parent,
                report.getAssociatedAt());
        return page(parent, report.getAssociatedAt(), window, Notice.class, notice -> notice.createdAt(),
                notice -> notice.id());
    }

    /** Conserva el límite de asociación y la proyección pública al continuar. */
    private <T> CursorPage<T> page(UUID parent, Instant since, CursorCodec.Window window, Class<T> type,
            Function<T, Instant> time, Function<T, UUID> id) {
        String where = " from incident_comments where incident_id=?";
        var args = new ArrayList<Object>(List.of(parent));
        if (since != null) {
            where += " and visibility='PUBLIC' and created_at>=?";
            args.add(Timestamp.from(since));
        }
        if (window.at() != null) {
            where += " and (created_at,id) > (?,?)";
            args.add(Timestamp.from(window.at()));
            args.add(window.id());
        }
        args.add(window.limit());
        String fields = since == null ? "*" : "id,body,created_at";
        var data = sql.sql("select " + fields + where + " order by created_at,id limit ?").params(args).query(type)
                .list();
        return window.page(data, time, id);
    }

    /** Recurso visible sin facultad de comunicación. */
    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Comunicación no permitida.");
    }
}
