package es.grupo18.urbanpulse.processing.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Function;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.model.Assignment;
import es.grupo18.urbanpulse.processing.model.IncidentStatusChange;
import es.grupo18.urbanpulse.processing.repository.WorkHistoryRepository;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;

/** Historia operativa en una instantánea que incluye los permisos de lectura. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class WorkQueries {
    private final IncidentAccess access;
    private final WorkHistoryRepository history;
    private final JdbcClient sql;

    private final CursorCodec cursors;

    /** Devuelve el único trabajo consultable por vía técnica o null para supervisión completa. */
    private UUID restriction(Scope scope) {
        var actor = access.account(scope.actor(), scope.token(), false);
        var parent = access.visible(actor, scope.incident(), false);
        if (IncidentAccess.isStaff(actor) || access.coordinates(actor, parent))
            return null;
        return history.current(scope.incident()).orElseThrow(WorkQueries::missing).id();
    }

    /**
     * Asignación del padre con control del episodio vigente.
     *
     * @param scope identidad y expediente
     * @param id    identificador solicitado
     * @return asignación del padre con control del episodio vigente
     */
    public Assignment assignment(Scope scope, UUID id) {
        UUID only = restriction(scope);
        if (only != null && !only.equals(id))
            throw missing();
        return history.assignment(scope.incident(), id).orElseThrow(WorkQueries::missing);
    }

    /**
     * Transición del padre dentro del ámbito actual.
     *
     * @param scope identidad y expediente
     * @param id    identificador solicitado
     * @return transición del padre dentro del ámbito actual
     */
    public IncidentStatusChange change(Scope scope, UUID id) {
        UUID only = restriction(scope);
        return history.change(scope.incident(), id).filter(c -> only == null || only.equals(c.assignmentId()))
                .orElseThrow(WorkQueries::missing);
    }

    /**
     * Asignaciones desde la más reciente.
     *
     * @param scope  identidad y expediente
     * @param cursor continuación opaca en el mismo ámbito
     * @param size   máximo de filas
     * @return asignaciones desde la más reciente
     */
    public CursorPage<Assignment> assignments(Scope scope, String cursor, int size) {
        return page(scope, cursor, size, Assignment.class, assignment -> assignment.assignedAt(),
                assignment -> assignment.id());
    }

    /**
     * Transiciones desde la más reciente.
     *
     * @param scope  identidad y expediente
     * @param cursor continuación opaca en el mismo ámbito
     * @param size   máximo de filas
     * @return transiciones desde la más reciente
     */
    public CursorPage<IncidentStatusChange> changes(Scope scope, String cursor, int size) {
        return page(scope, cursor, size, IncidentStatusChange.class, change -> change.changedAt(),
                change -> change.id());
    }

    /** Una persona técnica solo puede continuar mientras la misma asignación sea visible. */
    private <T> CursorPage<T> page(Scope scope, String cursor, int size, Class<T> type, Function<T, Instant> time,
            Function<T, UUID> id) {
        UUID only = restriction(scope);
        boolean work = type == Assignment.class;
        String order = work ? "assigned_at" : "changed_at";
        var window = cursors.open(cursor, size, "incidents/work/" + order + ":desc,id:desc", scope.actor(),
                scope.incident(), only);
        String from = work ? " from assignments where incident_id=?"
                : " from incident_status_changes where incident_id=?";
        var values = new ArrayList<Object>();
        values.add(scope.incident());
        if (only != null) {
            from += work ? " and id=?" : " and assignment_id=?";
            values.add(only);
        }
        if (window.at() != null) {
            from += " and (" + order + ",id) < (?,?)";
            values.add(Timestamp.from(window.at()));
            values.add(window.id());
        }
        values.add(window.limit());
        var rows = sql.sql("select *" + from + " order by " + order + " desc,id desc limit ?").params(values)
                .query(type).list();
        return window.page(rows, time, id);
    }

    /** El hijo oculto y el inexistente tienen la misma respuesta. */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "WORK_FACT_NOT_FOUND", "Hecho no encontrado.");
    }
}
