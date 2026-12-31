package es.grupo18.urbanpulse.processing.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.processing.dto.DepartmentReferralDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewOutcomeDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.model.DepartmentReferral;
import es.grupo18.urbanpulse.processing.model.PriorityDecision;
import es.grupo18.urbanpulse.processing.model.PrioritySource;
import es.grupo18.urbanpulse.processing.model.ReportInformationResponse;
import es.grupo18.urbanpulse.processing.model.ReportReview;
import es.grupo18.urbanpulse.processing.model.ReportStatusChange;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.repository.DepartmentReferralRepository;
import es.grupo18.urbanpulse.processing.repository.PriorityDecisionRepository;
import es.grupo18.urbanpulse.processing.repository.ReportInformationResponseRepository;
import es.grupo18.urbanpulse.processing.repository.ReportReviewRepository;
import es.grupo18.urbanpulse.processing.repository.ReportStatusChangeRepository;
import es.grupo18.urbanpulse.processing.repository.WorkHistoryRepository;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.reports.service.ReportAccess;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.time.BusinessTime;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

/**
 * Casos de uso transaccionales: cuenta → expediente → reporte → categoría, según el comando; nunca llamadas externas.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ProcessingService {

    /** Autorización común y bloqueos coordinados con Evidencias. */
    private final ReportAccess access;
    private final IncidentAccess incidentAccess;
    private final IncidentRepository incidents;
    private final ProcessingPersistence persistence;

    /** Agregado versionado. */
    private final ReportRepository reports;

    /** Historial de revisiones. */
    private final ReportReviewRepository reviews;

    /** Historial de prioridades. */
    private final PriorityDecisionRepository priorities;

    /** Respuestas a solicitudes exactas. */
    private final ReportInformationResponseRepository responses;

    /** Transiciones efectivas, sin alta inicial. */
    private final ReportStatusChangeRepository changes;

    /** Catálogo con bloqueo de desactivación. */
    private final CategoryRepository categories;

    /** Auditoría atómica con actor real. */
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    /** Reloj inyectado. */
    private final DepartmentReferralRepository referrals;
    private final DepartmentRepository departments;
    private final WorkHistoryRepository workHistory;
    private final Clock clock;
    private final ProcessingQueries queries;

    /**
     * Revisa un reporte ajeno y confirma categoría en VALIDATE.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión JWT
     * @param id           reporte
     * @param request      variante estricta
     * @return decisión confirmada al salir del proxy transaccional
     * @throws ApiException 401/403/404 por acceso, 409 por versión/estado, 422 por datos
     */
    @Transactional
    public ReviewDTO review(UUID actor, long tokenVersion, UUID id, ReviewRequest request) {
        User user = incidentAccess.account(actor, tokenVersion, true);
        Report report = locked(user, id);
        IncidentAccess.requireStaff(user);
        if (user.getId().equals(report.getReporter().getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_REVIEW_FORBIDDEN",
                    "No puedes revisar tu propio reporte.");
        }
        request.validate();
        expected(report.getVersion(), request.expectedReportVersion());
        ReportStatus from = report.getStatus();
        if (from != ReportStatus.REPORTED
                && !(from == ReportStatus.AWAITING_INFORMATION && request.decision() == ReviewDecision.REJECT)) {
            throw conflict("INVALID_REPORT_STATE");
        }
        Incident parent = report.getIncident();
        Category category = null;
        boolean first = request.decision() == ReviewDecision.VALIDATE
                && !reports.existsByIncident_IdAndStatus(parent.getId(), ReportStatus.VALIDATED);
        request.checkClassification(first);
        UUID previousCategory = parent.getCategory() == null ? null : parent.getCategory().getId();
        Instant at = now(report);
        if (first) {
            expected(parent.getVersion(), request.expectedIncidentVersion());
            category = categories.findForUpdate(request.categoryId()).orElseThrow(ProcessingService::invalidCategory);
            persistence.refresh(category);
            if (!category.isActive()) {
                throw invalidCategory();
            }
            parent.classify(category, at);
        }
        var review = new ReportReview(report, user, request.decision(), request.reason(), at);
        report.transition(review.getResultingStatus(), at);
        if (!first) {
            parent.touch(at);
        }
        reviews.save(review);
        changes.save(new ReportStatusChange(report, from, report.getStatus(), user, review.getReason(), null, at));
        flush();
        Map<String, String> details = new HashMap<>();
        details.put("reviewId", review.getId().toString());
        details.put("decision", review.getDecision().name());
        if (review.getReason() != null)
            details.put("reason", review.getReason());
        if (previousCategory != null)
            details.put("previousCategoryId", previousCategory.toString());
        if (category != null)
            details.put("categoryId", category.getId().toString());
        record(user, report, "REPORT_REVIEWED", details, at);
        CatalogChanges.classification(recorder, parent.getId(), parent.getVersion(), previousCategory,
                parent.getCategory() == null ? null : parent.getCategory().getId(), actor, at);
        return ProcessingQueries.dto(review);
    }

    /**
     * Consume la última solicitud pendiente, sin editar campos ni fotografías.
     *
     * @param actor        informante JWT
     * @param tokenVersion versión JWT
     * @param id           reporte
     * @param request      mensaje y versión del agregado
     * @return respuesta única y persistida
     * @throws ApiException acceso inválido, 409 por solicitud/versión o 422 por mensaje
     */
    @Transactional
    public InformationResponseDTO respond(UUID actor, long tokenVersion, UUID id, InformationResponseRequest request) {
        User user = incidentAccess.account(actor, tokenVersion, true);
        Report report = locked(user, id);
        if (!user.getId().equals(report.getReporter().getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REPORTER_REQUIRED", "Solo el informante puede responder.");
        }
        expected(report.getVersion(), request.expectedReportVersion());
        if (report.getStatus() != ReportStatus.AWAITING_INFORMATION)
            throw conflict("NO_PENDING_INFORMATION");
        ReportReview pending = reviews.findFirstByReport_IdOrderByReviewedAtDescIdDesc(id)
                .orElseThrow(() -> conflict("NO_PENDING_INFORMATION"));
        if (pending.getDecision() != ReviewDecision.REQUEST_INFORMATION
                || responses.existsByReview_Id(pending.getId())) {
            throw conflict("NO_PENDING_INFORMATION");
        }
        Instant at = now(report);
        var response = new ReportInformationResponse(pending, user, request.message(), at);
        responses.save(response);
        report.transition(ReportStatus.REPORTED, at);
        report.getIncident().touch(at);
        changes.save(new ReportStatusChange(report, ReportStatus.AWAITING_INFORMATION, ReportStatus.REPORTED, user,
                null, null, at));
        flush();
        record(user, report, "REPORT_INFORMATION_RESPONDED",
                Map.of("reviewId", pending.getId().toString(), "responseId", response.getId().toString()), at);
        return ProcessingQueries.dto(response, true);
    }

    /**
     * Registra un cambio manual de nivel, nunca una decisión repetida.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión JWT
     * @param id           expediente pendiente o derivado sin historial de trabajo
     * @param request      nivel, justificación y versión
     * @return decisión interna
     * @throws ApiException acceso inválido, 409 por estado/versión/nivel o 422 por texto
     */
    @Transactional
    public PriorityDecisionDTO prioritize(UUID actor, long tokenVersion, UUID id, PriorityRequest request) {
        User user = incidentAccess.account(actor, tokenVersion, true);
        Incident incident = incidentAccess.visible(user, id, true);
        if (incident.getStatus() == IncidentStatus.ASSIGNED_TO_DEPARTMENT) {
            if (!user.globalRoles().contains(RoleCode.ADMIN) && !incidentAccess.coordinates(user, incident)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "Sin competencia de prioridad departamental.");
            }
        } else if (incident.getStatus() == IncidentStatus.PENDING || !incidentAccess.coordinates(user, incident)) {
            IncidentAccess.requireStaff(user);
        }
        expected(incident.getVersion(), request.expectedIncidentVersion());
        incidentAccess.requireUndistributed(id);
        if (request.priority() == null)
            throw invalid("La prioridad es obligatoria.");
        if (reports.existsByIncident_IdAndReporter_IdAndStatusNot(id, actor, ReportStatus.REJECTED)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_PRIORITY_FORBIDDEN", "Existe un reporte propio activo.");
        }
        if (!reports.existsByIncident_IdAndStatus(id, ReportStatus.VALIDATED)) {
            throw conflict("VALIDATED_REPORT_REQUIRED");
        }
        Instant floor = incident.getAssignedDepartment() == null ? incidents.latestWorkActivity(List.of(id))
                : incidents.latestActorActivity(id, actor);
        Instant at = BusinessTime.after(clock.instant(), floor);
        var decision = new PriorityDecision(incident, user, request.priority(), PrioritySource.MANUAL,
                request.justification(), at);
        var previousPriority = incident.getPriority();
        incident.prioritize(request.priority(), at);
        priorities.save(decision);
        flush();
        var priorityDetails = new HashMap<String, String>();
        priorityDetails.put("decisionId", decision.getId().toString());
        priorityDetails.put("priority", decision.getPriority().name());
        priorityDetails.put("version", Long.toString(incident.getVersion()));
        if (previousPriority != null)
            priorityDetails.put("previousPriority", previousPriority.name());
        if (incident.getAssignedDepartment() != null)
            priorityDetails.put("departmentId", incident.getAssignedDepartment().getId().toString());
        recorder.record("INCIDENT_PRIORITY_CHANGED", "INCIDENT", id, actor, null, id, at, priorityDetails);
        return ProcessingQueries.dto(decision);
    }

    /**
     * Deriva el expediente o lo transfiere mientras el trabajo sigue sin distribuir.
     *
     * @param actor   cuenta autenticada
     * @param version versión de seguridad del JWT
     * @param id      expediente operativo
     * @param request destino, motivo y versión operativa
     * @return expediente tras la decisión o su representación vigente en la misma asignación
     */
    @Transactional
    public IncidentDTO refer(UUID actor, long version, UUID id, ReferralRequest request) {
        User user = incidentAccess.account(actor, version, true);
        Incident incident = incidentAccess.visible(user, id, true);
        IncidentAccess.requireStaff(user);
        expected(incident.getVersion(), request.getExpectedIncidentVersion());
        incidentAccess.requireUndistributed(id);
        if (reports.existsByIncident_IdAndReporter_IdAndStatusNot(id, actor, ReportStatus.REJECTED)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_REFERRAL_FORBIDDEN", "Existe un reporte propio activo.");
        }
        String reason = BusinessText.required(request.getReason(), 3, 2000);
        if (request.getDepartmentId() == null)
            throw invalid("Se requiere el departamento de destino.");
        boolean initial = incident.getStatus() == IncidentStatus.PENDING;
        Category category = incident.getCategory();
        if (initial) {
            if (incident.getPriority() == null || incident.getValidatedReportCount() == 0
                    || reports.hasPendingReviews(id)) {
                throw conflict("INCIDENT_NOT_READY");
            }
            UUID key = request.isCategoryPresent() ? request.getCategoryId()
                    : category == null ? null : category.getId();
            if (key == null)
                throw invalidCategory();
            category = categories.findForUpdate(key).orElseThrow(ProcessingService::invalidCategory);
            persistence.refresh(category);
            if (!category.isActive())
                throw invalidCategory();
        } else {
            if (incident.getStatus() != IncidentStatus.ASSIGNED_TO_DEPARTMENT)
                throw conflict("REFERRAL_STATE");
            if (request.isCategoryPresent())
                throw invalid("La transferencia conserva la categoría.");
        }
        var target = departments.findForUpdate(request.getDepartmentId())
                .orElseThrow(() -> invalid("Departamento de destino no disponible."));
        persistence.refresh(target);
        if (!target.isActive()) {
            throw invalid("Departamento de destino no disponible.");
        }
        if (initial || !target.getId().equals(incident.getAssignedDepartment().getId())) {
            Instant at = BusinessTime.after(clock.instant(), incidents.latestWorkActivity(List.of(id)));
            var previousDepartment = incident.getAssignedDepartment();
            var previousClassification = incident.getCategory();
            var referral = referrals.save(new DepartmentReferral(incident, target, category, user, reason, at));
            incident.refer(target, category, at);
            flush();
            var referralDetails = new HashMap<String, String>();
            referralDetails.put("referralId", referral.getId().toString());
            referralDetails.put("toDepartmentId", target.getId().toString());
            if (!initial)
                referralDetails.put("fromDepartmentId", previousDepartment.getId().toString());
            recorder.record(initial ? "DEPARTMENT_REFERRED" : "DEPARTMENT_TRANSFERRED", "INCIDENT", id, actor, null, id,
                    at, referralDetails);
            CatalogChanges.classification(recorder, id, incident.getVersion(),
                    previousClassification == null ? null : previousClassification.getId(), category.getId(), actor,
                    at);
            if (initial) {
                workHistory.referred(id, actor, at);
            }
        }
        return IncidentService.detail(incident, true);
    }

    /**
     * Consulta las decisiones internas del expediente en orden descendente.
     *
     * @param actor   cuenta autenticada
     * @param version versión de seguridad del JWT
     * @param id      expediente operativo
     * @param cursor  continuación opaca de la colección
     * @param size    número máximo de decisiones
     * @return historial y metadatos del mismo expediente
     */
    public CursorPage<DepartmentReferralDTO> referrals(UUID actor, long version, UUID id, String cursor, int size) {
        return queries.referrals(actor, version, id, cursor, size);
    }

    /**
     * Comprueba la pareja expediente y decisión antes de proyectar el historial.
     *
     * @param actor   cuenta autenticada
     * @param version versión de seguridad del JWT
     * @param id      expediente operativo
     * @param child   UUID de la decisión
     * @return decisión interna en el expediente autorizado
     */
    public DepartmentReferralDTO referral(UUID actor, long version, UUID id, UUID child) {
        return queries.referral(actor, version, id, child);
    }

    /**
     * Devuelve revisiones internas ordenadas y paginadas en SQL.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param cursor       continuación opaca de la colección
     * @param size         tamaño
     * @return revisiones internas ordenadas y paginadas en SQL
     */
    public CursorPage<ReviewDTO> reviews(UUID actor, long tokenVersion, UUID id, String cursor, int size) {
        return queries.reviews(actor, tokenVersion, id, cursor, size);
    }

    /**
     * Devuelve revisión interna de ese padre.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param child        revisión
     * @return revisión interna de ese padre
     * @throws ApiException 404 si la pareja no existe
     */
    public ReviewDTO review(UUID actor, long tokenVersion, UUID id, UUID child) {
        return queries.review(actor, tokenVersion, id, child);
    }

    /**
     * Devuelve decisiones internas paginadas en SQL.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param cursor       continuación opaca de la colección
     * @param size         tamaño
     * @return decisiones internas paginadas en SQL
     */
    public CursorPage<PriorityDecisionDTO> priorities(UUID actor, long tokenVersion, UUID id, String cursor, int size) {
        return queries.priorities(actor, tokenVersion, id, cursor, size);
    }

    /**
     * Devuelve decisión interna de ese padre.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param child        decisión
     * @return decisión interna de ese padre
     * @throws ApiException 404 si la pareja no existe
     */
    public PriorityDecisionDTO priority(UUID actor, long tokenVersion, UUID id, UUID child) {
        return queries.priority(actor, tokenVersion, id, child);
    }

    /**
     * Consulta las respuestas de un reporte visible en orden cronológico inverso. El titular y el personal global
     * pueden identificar al autor. El ámbito de coordinación o ejecución sobre un reporte ajeno validado solo habilita
     * la lectura sin identidad.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param cursor       continuación opaca de la colección
     * @param size         tamaño
     * @return respuestas autorizadas paginadas en SQL
     */
    public CursorPage<InformationResponseDTO> responses(UUID actor, long tokenVersion, UUID id, String cursor,
            int size) {
        return queries.responses(actor, tokenVersion, id, cursor, size);
    }

    /**
     * Comprueba el padre y aplica la misma política de identidad que en la colección.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param child        respuesta
     * @return respuesta con informante visible o null según el ámbito del lector
     * @throws ApiException 404 si la pareja no existe
     */
    public InformationResponseDTO response(UUID actor, long tokenVersion, UUID id, UUID child) {
        return queries.response(actor, tokenVersion, id, child);
    }

    /**
     * Devuelve resultado público sin identidad del personal ni motivos históricos de VALIDATE.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @return resultado público sin identidad del personal ni motivos históricos de VALIDATE
     */
    public ReviewOutcomeDTO outcome(UUID actor, long tokenVersion, UUID id) {
        return queries.outcome(actor, tokenVersion, id);
    }

    /**
     * Bloquea el agregado y traduce también un snapshot JPA precargado por un llamador.
     *
     * @param user cuenta bloqueada y revalidada
     * @param id   reporte solicitado
     * @return agregado visible bloqueado
     * @throws ApiException 409 si otra escritura invalidó la versión JPA
     */
    private Report locked(User user, UUID id) {
        try {
            return access.visible(user, id, true);
        } catch (ObjectOptimisticLockingFailureException exception) {
            throw conflict("PROCESSING_VERSION_MISMATCH");
        }
    }

    /**
     * Fuerza todos los registros pendientes antes de construir la respuesta.
     *
     * @throws ApiException 409 por carrera optimista sobre el agregado
     */
    private void flush() {
        try {
            persistence.flush();
        } catch (ObjectOptimisticLockingFailureException exception) {
            throw conflict("PROCESSING_VERSION_MISMATCH");
        }
    }

    /**
     * Comprueba la precondición de la operación después de bloquear y autorizar el agregado.
     *
     * @param version  versión efectiva de la fila bloqueada
     * @param expected versión presentada para esa misma fila
     * @throws ApiException con 422 si falta la versión o es negativa, y con 409 si difiere de la vigente
     */
    private static void expected(long version, Long expected) {
        if (expected == null || expected < 0)
            throw invalid("La versión debe ser un entero no negativo.");
        if (expected != version)
            throw conflict("PROCESSING_VERSION_MISMATCH");
    }

    /**
     * @param user    actor real
     * @param report  agregado
     * @param action  hecho único
     * @param details datos internos
     * @param at      instante común de la operación
     */
    private void record(User user, Report report, String action, Map<String, String> details, Instant at) {
        var values = new HashMap<>(details);
        values.put("version", Long.toString(report.getVersion()));
        values.put("status", report.getStatus().name());
        recorder.record(action, "REPORT", report.getId(), user.getId(), report.getId(), report.getIncident().getId(),
                at, values);
    }

    /**
     * Devuelve instante ordenado incluso si el reloj no avanza.
     *
     * @param report agregado bloqueado
     * @return instante ordenado incluso si el reloj no avanza
     */
    private Instant now(Report report) {
        return BusinessTime.after(clock.instant(), report.getUpdatedAt(), report.getAssociatedAt(),
                incidents.latestWorkActivity(List.of(report.getIncident().getId())));
    }

    /**
     * Devuelve conflicto sin datos privados.
     *
     * @param code código estable
     * @return conflicto sin datos privados
     */
    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code,
                "La operación no es compatible con el estado o versión actual.");
    }

    /**
     * Devuelve error semántico de catálogo.
     *
     * @return error semántico de catálogo
     */
    private static ApiException invalidCategory() {
        return invalid("La categoría no existe o está inactiva.");
    }

    /**
     * Devuelve error semántico.
     *
     * @param message texto público
     * @return error semántico
     */
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", message);
    }
}
