package es.grupo18.urbanpulse.processing.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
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
import es.grupo18.urbanpulse.processing.dto.DepartmentReferralPageDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponsePageDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionPageDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.PublicReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewOutcomeDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewPageDTO;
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
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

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
    private final EntityManager entities;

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
        staff(user);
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
            entities.refresh(category);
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
        if (first && !java.util.Objects.equals(previousCategory, category.getId())) {
            var classification = new HashMap<String,String>();
            classification.put("version",Long.toString(parent.getVersion()));
            classification.put("categoryId",category.getId().toString());
            if (previousCategory != null) classification.put("previousCategoryId",previousCategory.toString());
            recorder.record("INCIDENT_CLASSIFIED","INCIDENT",parent.getId(),actor,null,parent.getId(),at,classification);
        }
        return dto(review);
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
        return dto(response, true);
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
            staff(user);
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
        Instant at = BusinessTime.after(clock.instant(), incidents.latestWorkActivity(List.of(id)));
        var decision = new PriorityDecision(incident, user, request.priority(), PrioritySource.MANUAL,
                request.justification(), at);
        var previousPriority = incident.getPriority();
        incident.prioritize(request.priority(), at);
        priorities.save(decision);
        flush();
        var priorityDetails = new HashMap<String,String>();
        priorityDetails.put("decisionId",decision.getId().toString());
        priorityDetails.put("priority",decision.getPriority().name());
        priorityDetails.put("version",Long.toString(incident.getVersion()));
        if (previousPriority != null) priorityDetails.put("previousPriority",previousPriority.name());
        if (incident.getAssignedDepartment()!=null) priorityDetails.put("departmentId",incident.getAssignedDepartment().getId().toString());
        recorder.record("INCIDENT_PRIORITY_CHANGED","INCIDENT",id,actor,null,id,at,priorityDetails);
        return dto(decision);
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
        staff(user);
        expected(incident.getVersion(), request.getExpectedIncidentVersion());
        incidentAccess.requireUndistributed(id);
        if (reports.existsByIncident_IdAndReporter_IdAndStatusNot(id, actor, ReportStatus.REJECTED)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_REFERRAL_FORBIDDEN", "Existe un reporte propio activo.");
        }
        String reason = Report.normalizeText(request.getReason(), 3, 2000);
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
            entities.refresh(category);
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
        entities.refresh(target);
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
            var referralDetails = new HashMap<String,String>();
            referralDetails.put("referralId",referral.getId().toString());
            referralDetails.put("toDepartmentId",target.getId().toString());
            if (!initial) referralDetails.put("fromDepartmentId",previousDepartment.getId().toString());
            recorder.record(initial ? "DEPARTMENT_REFERRED" : "DEPARTMENT_TRANSFERRED","INCIDENT",id,actor,null,id,at,referralDetails);
            if (!java.util.Objects.equals(previousClassification,category)) {
                var classification = new HashMap<String,String>();
                classification.put("version",Long.toString(incident.getVersion()));
                classification.put("categoryId",category.getId().toString());
                if (previousClassification != null) classification.put("previousCategoryId",previousClassification.getId().toString());
                recorder.record("INCIDENT_CLASSIFIED","INCIDENT",id,actor,null,id,at,classification);
            }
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
     * @param p       página desde uno
     * @param size    número máximo de decisiones
     * @return historial y metadatos del mismo expediente
     */
    public DepartmentReferralPageDTO referrals(UUID actor, long version, UUID id, int p, int size) {
        User user = incidentAccess.account(actor, version, false);
        incidentAccess.operational(user, id, false);
        staff(user);
        var rows = referrals.findByIncident_Id(id, page(p, size, "referredAt"));
        return new DepartmentReferralPageDTO(rows.map(DepartmentReferralDTO::from).getContent(), metadata(rows));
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
        User user = incidentAccess.account(actor, version, false);
        incidentAccess.operational(user, id, false);
        staff(user);
        return DepartmentReferralDTO
                .from(referrals.findByIdAndIncident_Id(child, id).orElseThrow(ProcessingService::notFound));
    }

    /**
     * Devuelve revisiones internas ordenadas y paginadas en SQL.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param page         página
     * @param size         tamaño
     * @return revisiones internas ordenadas y paginadas en SQL
     */
    public ReviewPageDTO reviews(UUID actor, long tokenVersion, UUID id, int page, int size) {
        authorize(actor, tokenVersion, id, true);
        var result = reviews.findByReport_Id(id, page(page, size, "reviewedAt"));
        return new ReviewPageDTO(result.map(ProcessingService::dto).getContent(), metadata(result));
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
        authorize(actor, tokenVersion, id, true);
        return dto(reviews.findByIdAndReport_Id(child, id).orElseThrow(ProcessingService::notFound));
    }

    /**
     * Devuelve decisiones internas paginadas en SQL.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param page         página
     * @param size         tamaño
     * @return decisiones internas paginadas en SQL
     */
    public PriorityDecisionPageDTO priorities(UUID actor, long tokenVersion, UUID id, int page, int size) {
        incidentAccess.operational(incidentAccess.account(actor, tokenVersion, false), id, false);
        var result = priorities.findByIncident_Id(id, page(page, size, "decidedAt"));
        return new PriorityDecisionPageDTO(result.map(ProcessingService::dto).getContent(), metadata(result));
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
        incidentAccess.operational(incidentAccess.account(actor, tokenVersion, false), id, false);
        return dto(priorities.findByIdAndIncident_Id(child, id).orElseThrow(ProcessingService::notFound));
    }

    /**
     * Devuelve respuestas autorizadas paginadas en SQL.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param page         página
     * @param size         tamaño
     * @return respuestas autorizadas paginadas en SQL
     */
    public InformationResponsePageDTO responses(UUID actor, long tokenVersion, UUID id, int page, int size) {
        User user = incidentAccess.account(actor, tokenVersion, false);
        boolean identify = ReportAccess.canIdentifyReporter(user, access.visible(user, id, false));
        var result = responses.findByReport_Id(id, page(page, size, "respondedAt"));
        return new InformationResponsePageDTO(result.map(r -> dto(r, identify)).getContent(), metadata(result));
    }

    /**
     * Devuelve respuesta de ese padre.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @param child        respuesta
     * @return respuesta de ese padre
     * @throws ApiException 404 si la pareja no existe
     */
    public InformationResponseDTO response(UUID actor, long tokenVersion, UUID id, UUID child) {
        User user = incidentAccess.account(actor, tokenVersion, false);
        boolean identify = ReportAccess.canIdentifyReporter(user, access.visible(user, id, false));
        return dto(responses.findByIdAndReport_Id(child, id).orElseThrow(ProcessingService::notFound), identify);
    }

    /**
     * Devuelve resultado público sin identidad del personal ni motivos históricos de VALIDATE.
     *
     * @param actor        sujeto
     * @param tokenVersion JWT
     * @param id           padre
     * @return resultado público sin identidad del personal ni motivos históricos de VALIDATE
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewOutcomeDTO outcome(UUID actor, long tokenVersion, UUID id) {
        Report report = authorize(actor, tokenVersion, id, false);
        PublicReviewDTO latest = reviews.findFirstByReport_IdOrderByReviewedAtDescIdDesc(id)
                .map(r -> new PublicReviewDTO(r.getDecision(), r.getReviewedAt(), r.getResultingStatus(),
                        r.getDecision() == ReviewDecision.VALIDATE ? null : r.getReason(), "Ayuntamiento"))
                .orElse(null);
        return new ReviewOutcomeDTO(id, report.getStatus(), report.getStatus() == ReportStatus.AWAITING_INFORMATION,
                latest);
    }

    /**
     * Devuelve reporte visible con cuenta revalidada.
     *
     * @param actor    sujeto
     * @param version  JWT
     * @param id       padre
     * @param internal requiere personal
     * @return reporte visible con cuenta revalidada
     */
    private Report authorize(UUID actor, long version, UUID id, boolean internal) {
        User user = incidentAccess.account(actor, version, false);
        Report report = access.visible(user, id, false);
        if (internal)
            staff(user);
        return report;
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
            reports.flush();
        } catch (ObjectOptimisticLockingFailureException exception) {
            throw conflict("PROCESSING_VERSION_MISMATCH");
        }
    }

    /**
     * @param user cuenta vigente
     * @throws ApiException 403 sin permiso global
     */
    private static void staff(User user) {
        if (!IncidentAccess.isStaff(user))
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
    }

    /**
     * @param report   agregado bloqueado
     * @param expected versión enviada
     * @throws ApiException 422 si falta/no válida, 409 si obsoleta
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
        recorder.record(action,"REPORT",report.getId(),user.getId(),report.getId(),report.getIncident().getId(),at,values);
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
     * Devuelve paginación SQL.
     *
     * @param p    página
     * @param s    tamaño
     * @param date campo temporal cerrado
     * @return paginación SQL
     */
    private static PageRequest page(int p, int s, String date) {
        PageMetadata.validate(p, s);
        return PageRequest.of(p - 1, s, Sort.by(Sort.Direction.DESC, date, "id"));
    }

    /**
     * Devuelve metadatos compartidos.
     *
     * @param p página consultada
     * @return metadatos compartidos
     */
    private static PageMetadata metadata(Page<?> p) {
        return new PageMetadata(p.getNumber() + 1, p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    /**
     * Devuelve DTO interno de revisión.
     *
     * @param r entidad autorizada
     * @return DTO interno de revisión
     */
    private static ReviewDTO dto(ReportReview r) {
        return new ReviewDTO(r.getId(), r.getReport().getId(), r.getDecision(), r.getReason(),
                UserSummaryDTO.from(r.getReviewedBy()), r.getReviewedAt(), r.getResultingStatus());
    }

    /**
     * Devuelve DTO interno de prioridad.
     *
     * @param d entidad autorizada
     * @return DTO interno de prioridad
     */
    private static PriorityDecisionDTO dto(PriorityDecision d) {
        return new PriorityDecisionDTO(d.getId(), d.getIncident().getId(),
                d.getDepartment() == null ? null : d.getDepartment().getId(), d.getPriority(), d.getSource(),
                d.getJustification(), UserSummaryDTO.from(d.getDecidedBy()), d.getDecidedAt());
    }

    /**
     * Devuelve respuesta sin identidad de personal.
     *
     * @param r entidad autorizada
     * @return respuesta sin identidad de personal
     */
    private static InformationResponseDTO dto(ReportInformationResponse r, boolean identify) {
        return new InformationResponseDTO(r.getId(), r.getReport().getId(), r.getReview().getId(), r.getMessage(),
                identify ? UserSummaryDTO.from(r.getRespondedBy()) : null, r.getRespondedAt());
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
     * Devuelve error indistinguible de recurso anidado.
     *
     * @return error indistinguible de recurso anidado
     */
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "PROCESSING_RESOURCE_NOT_FOUND", "Recurso no encontrado.");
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
