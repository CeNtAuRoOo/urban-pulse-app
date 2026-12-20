package es.grupo18.urbanpulse.processing.service;

import es.grupo18.urbanpulse.shared.validation.BusinessText;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.dto.WorkRequest;
import es.grupo18.urbanpulse.processing.model.Assignment;
import es.grupo18.urbanpulse.processing.model.IncidentStatusChange;
import es.grupo18.urbanpulse.processing.repository.WorkHistoryRepository;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

import static es.grupo18.urbanpulse.incidents.model.IncidentStatus.ASSIGNED_TO_DEPARTMENT;
import static es.grupo18.urbanpulse.incidents.model.IncidentStatus.CLOSED;
import static es.grupo18.urbanpulse.incidents.model.IncidentStatus.IN_PROGRESS;
import static es.grupo18.urbanpulse.incidents.model.IncidentStatus.RESOLVED;
import static es.grupo18.urbanpulse.incidents.model.IncidentStatus.WORK_ASSIGNED;

/** Coordina el agregado JPA y sus hechos JDBC en la misma transacción. */
@Service
@Transactional
public class WorkService {
    private final IncidentAccess access;
    private final IncidentRepository incidents;
    private final ReportRepository reports;
    private final WorkHistoryRepository history;
    private final Clock clock;

    /**
     * Vincula los repositorios que participan en la transacción del expediente.
     *
     * @param access    política contextual
     * @param incidents consulta de expedientes
     * @param reports   comprobaciones sobre reportes asociados
     * @param history   historial transaccional
     * @param clock     reloj de negocio
     */
    WorkService(IncidentAccess access, IncidentRepository incidents, ReportRepository reports,
            WorkHistoryRepository history, Clock clock) {
        this.access = access;
        this.incidents = incidents;
        this.reports = reports;
        this.history = history;
        this.clock = clock;
    }

    /**
     * Identidad autenticada y expediente de la ruta.
     *
     * @param actor    sujeto autenticado
     * @param token    versión de seguridad
     * @param incident expediente solicitado
     */
    public record Scope(UUID actor, long token, UUID incident) {
    }

    /** Instantánea obtenida después de bloquear cuentas y padre. */
    private record Decision(Incident parent, Assignment current, Instant floor) {
    }

    /** Autoriza antes de comunicar versiones o estados. La competencia técnica es independiente del rol global. */
    private Decision lock(Scope scope, WorkRequest request, UUID observed, boolean execution) {
        history.shareOrganization();
        history.accounts(scope.actor(), request.technician(), request.team());
        var user = access.account(scope.actor(), scope.token(), false);
        Incident parent = access.visible(user, scope.incident(), true);
        if (execution) {
            if (!incidents.executes(scope.actor(), scope.incident()))
                throw forbidden();
        } else if ((!user.globalRoles().contains(RoleCode.ADMIN) && !access.coordinates(user, parent))
                || reports.existsByIncident_IdAndReporter_IdAndStatusNot(scope.incident(), scope.actor(),
                        ReportStatus.REJECTED)) {
            throw forbidden();
        }
        Assignment current = history.current(scope.incident()).orElse(null);
        if (observed != null && (current == null || !observed.equals(current.id()))) {
            boolean supervision = IncidentAccess.isStaff(user) || access.coordinates(user, parent);
            if (!supervision || history.assignment(scope.incident(), observed).isEmpty())
                throw new ApiException(HttpStatus.NOT_FOUND, "ASSIGNMENT_NOT_FOUND", "Trabajo no encontrado.");
        }
        if (parent.getVersion() != request.version())
            throw conflict("PROCESSING_VERSION_MISMATCH");
        if (!Objects.equals(observed, current == null ? null : current.id()))
            throw conflict("ASSIGNMENT_MISMATCH");
        return new Decision(parent, current, incidents.latestActorActivity(scope.incident(), scope.actor()));
    }

    /**
     * Crea una asignación o sustituye el trabajo observado bajo el mismo bloqueo.
     *
     * @param scope   identidad y expediente
     * @param request comando validado
     * @return la nueva asignación pendiente de aceptación
     */
    public Assignment assign(Scope scope, WorkRequest request) {
        Decision decision = lock(scope, request, request.assignment(), false);
        Incident parent = decision.parent();
        var unit = parent.getAssignedDepartment();
        if (unit == null || !unit.isActive() || parent.getCategory() == null || parent.getPriority() == null
                || parent.getValidatedReportCount() == 0
                || (decision.current() == null ? parent.getStatus() != ASSIGNED_TO_DEPARTMENT
                        : parent.getStatus() != WORK_ASSIGNED && parent.getStatus() != IN_PROGRESS))
            throw conflict("WORK_STATE");
        String reason = BusinessText.required(request.text(), 3, 1000);
        UUID team = request.team();
        UUID episode = null;
        if ((team == null) == (request.technician() == null))
            throw invalidTarget();
        WorkHistoryRepository.Target target;
        if (team == null) {
            target = history.episode(unit.getId(), request.technician()).orElseThrow(WorkService::invalidTarget);
            episode = target.id();
            if (scope.actor().equals(request.technician()))
                throw forbidden();
        } else {
            target = history.team(unit.getId(), team).orElseThrow(WorkService::invalidTarget);
            if (history.member(scope.actor(), team))
                throw forbidden();
        }
        Instant at = BusinessTime.after(clock.instant(), decision.floor(), target.since());
        if (decision.current() != null) {
            if (Objects.equals(decision.current().teamId(), team)
                    && Objects.equals(decision.current().departmentMembershipId(), episode))
                throw conflict("ALREADY_ASSIGNED");
            history.end(decision.current().id(), scope.actor(), at, "REASSIGNED", reason);
        }
        var next = history.create(scope.incident(), unit.getId(), team, episode, scope.actor(), reason, at);
        transition(decision.parent(), at, scope.actor(), WORK_ASSIGNED, next.id(), reason, null);
        return next;
    }

    /**
     * Registra la primera aceptación de la asignación individual o colectiva.
     *
     * @param scope   identidad y expediente
     * @param id      identificador solicitado
     * @param request comando validado
     * @return asignación con su actor e instante de aceptación
     */
    public Assignment accept(Scope scope, UUID id, WorkRequest request) {
        Decision decision = lock(scope, request, id, true);
        if (decision.current().acceptedAt() != null)
            throw conflict("ALREADY_ACCEPTED");
        if (decision.parent().getStatus() != WORK_ASSIGNED)
            throw conflict("WORK_STATE");
        Instant at = BusinessTime.after(clock.instant(), decision.floor());
        var accepted = history.accept(id, scope.actor(), at);
        decision.parent().work(WORK_ASSIGNED, at);
        return accepted;
    }

    /**
     * Retira el trabajo y devuelve el expediente a la cola departamental.
     *
     * @param scope   identidad y expediente
     * @param id      identificador solicitado
     * @param request comando validado
     * @return asignación finalizada con el motivo de retirada
     */
    public Assignment withdraw(Scope scope, UUID id, WorkRequest request) {
        Decision decision = lock(scope, request, id, false);
        String reason = BusinessText.required(request.text(), 3, 2000);
        Instant at = BusinessTime.after(clock.instant(), decision.floor());
        var result = history.end(id, scope.actor(), at, "WITHDRAWN", reason);
        transition(decision.parent(), at, scope.actor(), ASSIGNED_TO_DEPARTMENT, id, reason, null);
        return result;
    }

    /**
     * Aplica la transición solicitada y registra el hecho en el historial.
     *
     * @param scope   identidad y expediente
     * @param request comando validado
     * @return transición persistida
     */
    public IncidentStatusChange change(Scope scope, WorkRequest request) {
        IncidentStatus next = request.target();
        boolean execution = next == IN_PROGRESS || next == RESOLVED;
        Decision decision = lock(scope, request, request.assignment(), execution);
        Instant at = BusinessTime.after(clock.instant(), decision.floor());
        IncidentStatus from = decision.parent().getStatus();
        String reason = null;
        String notes = null;
        if (execution) {
            if (decision.current() == null || decision.current().acceptedAt() == null
                    || from != (next == IN_PROGRESS ? WORK_ASSIGNED : IN_PROGRESS))
                throw conflict("WORK_STATE");
            if (next == RESOLVED) {
                notes = BusinessText.required(request.text(), 3, 5000);
                history.end(decision.current().id(), scope.actor(), at, "RESOLVED", null);
            }
        } else {
            if (from != RESOLVED || next != CLOSED && next != ASSIGNED_TO_DEPARTMENT)
                throw conflict("WORK_STATE");
            reason = BusinessText.required(request.text(), 3, 2000);
            if (next == CLOSED) {
                if (scope.actor().equals(history.resolver(scope.incident())))
                    throw forbidden();
                if (reports.hasPendingReviews(scope.incident()))
                    throw conflict("PENDING_REPORTS");
            }
        }
        return transition(decision.parent(), at, scope.actor(), next, request.assignment(), reason, notes);
    }

    /** Omite autotransiciones, conservando el avance de versión en toda sustitución. */
    private IncidentStatusChange transition(Incident parent, Instant at, UUID actor, IncidentStatus next, UUID assignment,
            String reason, String notes) {
        IncidentStatus from = parent.getStatus();
        parent.work(next, at);
        return from == next ? null
                : history.record(parent.getId(), assignment, actor, from.name(), next.name(), at,
                        reason, notes);
    }

    /** Conflicto sobre un expediente autorizado. */
    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code, "El trabajo no admite esta operación.");
    }

    /** Competencia insuficiente o conflicto de interés. */
    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operación de trabajo no permitida.");
    }

    /** Evita revelar la causa de inelegibilidad fuera del ámbito departamental. */
    private static ApiException invalidTarget() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_TARGET", "Destinatario no elegible.");
    }
}
