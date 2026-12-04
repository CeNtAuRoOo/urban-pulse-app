package es.grupo18.urbanpulse.processing.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/** Historia operativa en una instantánea que incluye los permisos de lectura. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class WorkQueries {
    private final IncidentAccess access;
    private final WorkHistoryRepository history;
    private final JdbcClient sql;

    /**
     * Dependencias de la operación municipal.
     *
     * @param access  política contextual
     * @param history historial transaccional
     * @param sql     conexión de la transacción
     */
    WorkQueries(IncidentAccess access, WorkHistoryRepository history, JdbcClient sql) {
        this.access = access;
        this.history = history;
        this.sql = sql;
    }

    /**
     * Página de hechos del mismo tipo y ámbito.
     *
     * @param <T>        tipo de hecho
     * @param data       hechos visibles
     * @param pagination totales del ámbito autorizado
     */
    public record Facts<T>(List<T> data, PageMetadata pagination) {
    }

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
     * @param scope identidad y expediente
     * @param page  número de página desde uno
     * @param size  máximo de filas
     * @return asignaciones desde la más reciente
     */
    public Facts<Assignment> assignments(Scope scope, int page, int size) {
        return page(scope, page, size, Assignment.class);
    }

    /**
     * Transiciones desde la más reciente.
     *
     * @param scope identidad y expediente
     * @param page  número de página desde uno
     * @param size  máximo de filas
     * @return transiciones desde la más reciente
     */
    public Facts<IncidentStatusChange> changes(Scope scope, int page, int size) {
        return page(scope, page, size, IncidentStatusChange.class);
    }

    /** Aplica idéntico predicado a filas y total antes de paginar. */
    private <T> Facts<T> page(Scope scope, int page, int size, Class<T> type) {
        PageMetadata.validate(page, size);
        UUID only = restriction(scope);
        boolean work = type == Assignment.class;
        String from = work ? " from assignments where incident_id=?"
                : " from incident_status_changes where incident_id=?";
        var values = new ArrayList<Object>();
        values.add(scope.incident());
        if (only != null) {
            from += work ? " and id=?" : " and assignment_id=?";
            values.add(only);
        }
        long count = sql.sql("select count(*)" + from).params(values).query(Long.class).single();
        values.add(size);
        values.add((page - 1) * size);
        String order = work ? " assigned_at" : " changed_at";
        var rows = sql.sql("select *" + from + " order by" + order + " desc,id desc limit ? offset ?").params(values)
                .query(type).list();
        return new Facts<>(rows, new PageMetadata(page, size, count, (int) Math.ceilDiv(count, size)));
    }

    /** El hijo oculto y el inexistente tienen la misma respuesta. */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "WORK_FACT_NOT_FOUND", "Hecho no encontrado.");
    }
}
