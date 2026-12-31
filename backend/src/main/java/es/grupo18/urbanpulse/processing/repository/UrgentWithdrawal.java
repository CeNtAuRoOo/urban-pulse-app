package es.grupo18.urbanpulse.processing.repository;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.audit.outbox.AuditRecorder.Fact;
import es.grupo18.urbanpulse.identity.service.AccountWork;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/** Retirada en conjunto bajo el bloqueo exclusivo de organización y de las cuentas implicadas. */
@Repository
class UrgentWithdrawal implements AccountWork {
    /** Trabajos que pierden su último destinatario. La topología permanece bloqueada hasta el commit. */
    private static final String AFFECTED = """
            from incidents i join assignments a on a.incident_id=i.id and a.ended_at is null
            where a.department_membership_id in
                (select id from department_memberships where user_id=:target)
               or a.team_id in (select m.team_id from municipal_team_members m
                   where m.user_id=:target and m.eligible and not exists (
                       select from municipal_team_members other where other.team_id=m.team_id
                       and other.eligible and other.user_id<>:target))
            """;

    private final JdbcClient sql;
    private final Clock clock;
    private final AuditRecorder recorder;

    /**
     * Dependencias de la operación municipal.
     *
     * @param sql      conexión de la transacción
     * @param clock    reloj de negocio
     * @param recorder registro transaccional de las retiradas
     */
    UrgentWithdrawal(JdbcClient sql, Clock clock, AuditRecorder recorder) {
        this.recorder = recorder;
        this.sql = sql;
        this.clock = clock;
    }

    /**
     * Con las cuentas y la organización ya bloqueadas en exclusiva, bloquea por UUID los expedientes que perderían su
     * último ejecutor elegible. Retira cada trabajo, devuelve el expediente al departamento y registra ambos efectos
     * dentro de la transacción de baja. Conserva los trabajos que tienen relevo.
     *
     * @param actor    administrador responsable de la baja
     * @param target   usuario que deja de ser elegible
     * @param previous última actualización de la cuenta
     * @return instante común de la baja y de sus retiradas, posterior a la actividad afectada
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Instant withdraw(UUID actor, UUID target, Instant previous) {
        sql.sql("select count(*) from (select i.id " + AFFECTED + " order by i.id for update of i) locked")
                .param("target", target).query(Long.class).single();
        var observed = BusinessTime.after(clock.instant(), previous);
        var rows = sql.sql("""
                with affected as materialized (
                    select i.id, i.status, a.id as work, %s as last_activity
                    %s
                ), moment as (
                    select greatest(:observed, greatest(max(last_activity),
                        (select max(episode_activity(id)) from department_memberships where user_id=:target))
                        + interval '1 microsecond') as at_time from affected
                ), ended as (
                    update assignments a set ended_by=:actor, ended_at=m.at_time, outcome='WITHDRAWN',
                        end_reason='Retirada por desactivación administrativa de la última cuenta técnica elegible.'
                    from affected f, moment m where a.id=f.work
                    returning a.id,a.incident_id,a.end_reason,a.ended_at
                ), returned as (
                    update incidents i set status='ASSIGNED_TO_DEPARTMENT',version=i.version+1,updated_at=e.ended_at
                    from ended e where i.id=e.incident_id returning i.id
                ), facts as (
                    insert into incident_status_changes(incident_id,assignment_id,changed_by_user_id,
                        from_status,to_status,changed_at,reason)
                    select f.id,e.id,:actor,f.status,'ASSIGNED_TO_DEPARTMENT',e.ended_at,e.end_reason
                    from affected f join ended e on e.id=f.work join returned r on r.id=f.id
                    returning id,incident_id,assignment_id,from_status,to_status
                )
                select m.at_time,f.id,f.incident_id,f.assignment_id,f.from_status,f.to_status
                from moment m left join facts f on true
                """.formatted(IncidentRepository.LAST_WORK_ACTIVITY, AFFECTED)).param("target", target)
                .param("actor", actor).param("observed", Timestamp.from(observed))
                .query((rs, row) -> new Withdrawal(rs.getTimestamp(1).toInstant(), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6)))
                .list();
        var facts = new ArrayList<Fact>();
        for (var row : rows) {
            if (row.id() == null)
                continue;
            facts.add(WorkHistoryRepository.ended(row.incident(), row.assignment(), "WITHDRAWN"));
            facts.add(
                    WorkHistoryRepository.transition(row.incident(), row.id(), row.assignment(), row.from(), row.to()));
        }
        Instant at = rows.getFirst().at();
        recorder.recordAll(actor, at, facts);
        return at;
    }

    private record Withdrawal(Instant at, UUID id, UUID incident, UUID assignment, String from, String to) {
    }
}
