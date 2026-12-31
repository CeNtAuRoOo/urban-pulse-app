package es.grupo18.urbanpulse.processing.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder.Fact;
import es.grupo18.urbanpulse.processing.model.Assignment;
import es.grupo18.urbanpulse.processing.model.IncidentStatusChange;

/** Hechos de trabajo locales del expediente. El servicio autoriza el padre antes de consultar el historial. */
@Repository
public class WorkHistoryRepository {
    private final JdbcClient sql;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    /**
     * Comparte la transacción en la que se actualiza el expediente.
     *
     * @param sql      acceso a la transacción del expediente
     * @param recorder registro obligatorio del efecto en la misma transacción de dominio
     */
    public WorkHistoryRepository(JdbcClient sql, es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder) {
        this.sql = sql;
        this.recorder = recorder;
    }

    /**
     * Inserta la transición inicial con el instante de la derivación.
     *
     * También registra la transición inicial en la Outbox dentro de la misma transacción.
     *
     * @param incident expediente bloqueado
     * @param actor    responsable
     * @param at       instante compartido con la derivación
     */
    public void referred(UUID incident, UUID actor, Instant at) {
        record(incident, null, actor, "PENDING", "ASSIGNED_TO_DEPARTMENT", at, null, null);
    }

    /**
     * Recupera la asignación del expediente incluso después de finalizarla.
     *
     * @param incident   expediente autorizado
     * @param assignment identificador del trabajo
     * @return trabajo si pertenece al expediente
     */
    public Optional<Assignment> assignment(UUID incident, UUID assignment) {
        return sql.sql("select * from assignments where incident_id=? and id=?").params(incident, assignment)
                .query(Assignment.class).optional();
    }

    /**
     * Recupera un hecho bajo su expediente.
     *
     * @param incident expediente autorizado
     * @param change   identificador del hecho
     * @return transición si pertenece al expediente
     */
    public Optional<IncidentStatusChange> change(UUID incident, UUID change) {
        return sql.sql("select * from incident_status_changes where incident_id=? and id=?").params(incident, change)
                .query(IncidentStatusChange.class).optional();
    }

    /**
     * Toma la clave transaccional de organización en modo compartido antes de las cuentas y del expediente. Las
     * alteraciones de la organización usan la misma clave en exclusiva hasta completar la transacción.
     */
    public void shareOrganization() {
        sql.sql("select true from pg_advisory_xact_lock_shared(182011,1)").query(Boolean.class).single();
    }

    /**
     * Bloquea las cuentas de la decisión en orden UUID de PostgreSQL entre la reserva compartida y el bloqueo del
     * expediente. Sin destinatario nuevo solo bloquea al actor.
     *
     * @param actor      cuenta autenticada
     * @param technician cuenta técnica individual o null
     * @param team       equipo cuyos miembros activos se bloquean, o null
     */
    public void accounts(UUID actor, UUID technician, UUID team) {
        sql.sql("""
                select id from users where id in (?,?) or id in
                  (select user_id from municipal_team_members where team_id=? and active)
                order by id for update
                """).params(actor, technician, team).query(UUID.class).list();
    }

    /**
     * Destinatario elegible y fecha de las condiciones que habilitan la asignación.
     *
     * @param id    episodio individual o equipo
     * @param since límite temporal del destinatario
     */
    public record Target(UUID id, Instant since) {
    }

    /**
     * Busca al destinatario individual en el catálogo de técnicos elegibles.
     *
     * @param department departamento responsable
     * @param technician cuenta técnica individual
     * @return episodio técnico vigente en el departamento
     */
    public Optional<Target> episode(UUID department, UUID technician) {
        return sql.sql(
                "select id, eligibility_floor as since from municipal_technicians where department_id=? and user_id=? and eligible")
                .params(department, technician).query(Target.class).optional();
    }

    /**
     * Equipo disponible con al menos una persona elegible.
     *
     * @param department departamento responsable
     * @param team       equipo destinatario
     * @return equipo disponible con al menos una persona elegible
     */
    public Optional<Target> team(UUID department, UUID team) {
        return sql.sql("""
                select team_id as id, min(eligibility_floor) as since from municipal_team_members
                where department_id=? and team_id=? and eligible group by team_id
                """).params(department, team).query(Target.class).optional();
    }

    /**
     * Comprueba si el supervisor figura entre los ejecutores elegibles del equipo.
     *
     * @param actor cuenta autenticada
     * @param team  equipo destinatario
     * @return si el supervisor se designaría indirectamente
     */
    public boolean member(UUID actor, UUID team) {
        return sql.sql("select exists(select from municipal_team_members where user_id=? and team_id=? and eligible)")
                .params(actor, team).query(Boolean.class).single();
    }

    /**
     * Trabajo vigente bajo la protección del padre o de la instantánea de lectura.
     *
     * @param incident expediente autorizado
     * @return trabajo vigente bajo la protección del padre o de la instantánea de lectura
     */
    public Optional<Assignment> current(UUID incident) {
        return sql.sql("select * from assignments where incident_id=? and ended_at is null").param(incident)
                .query(Assignment.class).optional();
    }

    /**
     * Asignación creada después de liberar el índice parcial.
     *
     * También registra la asignación en la Outbox dentro de la misma transacción.
     *
     * @param incident   expediente autorizado
     * @param department departamento responsable
     * @param team       equipo destinatario
     * @param episode    episodio departamental
     * @param actor      cuenta autenticada
     * @param reason     motivo normalizado
     * @param at         instante común de la operación
     * @return asignación creada después de liberar el índice parcial
     */
    public Assignment create(UUID incident, UUID department, UUID team, UUID episode, UUID actor, String reason,
            Instant at) {
        var assignment = sql
                .sql("""
                        insert into assignments(incident_id,department_id,team_id,department_membership_id,assigned_by,reason,assigned_at)
                        values(?,?,?,?,?,?,?) returning *
                        """)
                .params(incident, department, team, episode, actor, reason, Timestamp.from(at)).query(Assignment.class)
                .single();
        var details = new java.util.HashMap<String, String>();
        details.put("departmentId", department.toString());
        if (team != null)
            details.put("teamId", team.toString());
        if (episode != null)
            details.put("technicianMembershipId", episode.toString());
        recorder.record("WORK_ASSIGNED", "ASSIGNMENT", assignment.id(), actor, null, incident, at, details);
        return assignment;
    }

    /**
     * Primera aceptación colectiva o individual.
     *
     * También registra la aceptación en la Outbox dentro de la misma transacción.
     *
     * @param id    identificador solicitado
     * @param actor cuenta autenticada
     * @param at    instante común de la operación
     * @return primera aceptación colectiva o individual
     */
    public Assignment accept(UUID id, UUID actor, Instant at) {
        var assignment = sql.sql("""
                update assignments set accepted_by=?,accepted_at=?
                where id=? and ended_at is null and accepted_at is null returning *
                """).params(actor, Timestamp.from(at), id).query(Assignment.class).single();
        recorder.record("WORK_ACCEPTED", "ASSIGNMENT", id, actor, null, assignment.incidentId(), at,
                java.util.Map.of());
        return assignment;
    }

    /**
     * Episodio finalizado con su aceptación original.
     *
     * También registra la finalización en la Outbox dentro de la misma transacción.
     *
     * @param id      identificador solicitado
     * @param actor   cuenta autenticada
     * @param at      instante común de la operación
     * @param outcome resultado de la finalización
     * @param reason  motivo normalizado
     * @return episodio finalizado con su aceptación original
     */
    public Assignment end(UUID id, UUID actor, Instant at, String outcome, String reason) {
        var assignment = sql.sql("""
                update assignments set ended_by=?,ended_at=?,outcome=?,end_reason=?
                where id=? and ended_at is null returning *
                """).params(actor, Timestamp.from(at), outcome, reason, id).query(Assignment.class).single();
        recorder.recordAll(actor, at, List.of(ended(assignment.incidentId(), id, outcome)));
        return assignment;
    }

    /**
     * Hecho inmutable vinculado al trabajo afectado.
     *
     * También registra el cambio de estado en la Outbox dentro de la misma transacción.
     *
     * @param incident   expediente autorizado
     * @param assignment trabajo afectado
     * @param actor      cuenta autenticada
     * @param from       estado anterior
     * @param to         estado resultante
     * @param at         instante común de la operación
     * @param reason     motivo normalizado
     * @param notes      notas de resolución
     * @return hecho inmutable vinculado al trabajo afectado
     */
    public IncidentStatusChange record(UUID incident, UUID assignment, UUID actor, String from, String to, Instant at,
            String reason, String notes) {
        var change = sql.sql("""
                insert into incident_status_changes(incident_id,assignment_id,changed_by_user_id,from_status,
                    to_status,changed_at,reason,resolution_notes) values(?,?,?,?,?,?,?,?) returning *
                """).params(incident, assignment, actor, from, to, Timestamp.from(at), reason, notes)
                .query(IncidentStatusChange.class).single();
        recorder.recordAll(actor, at, List.of(transition(incident, change.id(), assignment, from, to)));
        return change;
    }

    /** Los mismos hechos se usan al finalizar un trabajo individual y al retirar todos los de una cuenta. */
    static Fact ended(UUID incident, UUID assignment, String outcome) {
        return new Fact("WORK_ENDED", "ASSIGNMENT", assignment, null, incident, Map.of("outcome", outcome));
    }

    /** Una derivación inicial todavía no tiene asignación. */
    static Fact transition(UUID incident, UUID change, UUID assignment, String from, String to) {
        var details = new HashMap<String, String>();
        details.put("changeId", change.toString());
        details.put("fromStatus", from);
        details.put("toStatus", to);
        if (assignment != null)
            details.put("assignmentId", assignment.toString());
        return new Fact("INCIDENT_STATUS_CHANGED", "INCIDENT", incident, null, incident, details);
    }

    /**
     * Autor de la resolución vigente.
     *
     * @param incident expediente autorizado
     * @return autor de la resolución vigente
     */
    public UUID resolver(UUID incident) {
        return sql.sql("""
                select changed_by_user_id from incident_status_changes where incident_id=? and to_status='RESOLVED'
                order by changed_at desc,id desc limit 1
                """).param(incident).query(UUID.class).single();
    }
}
