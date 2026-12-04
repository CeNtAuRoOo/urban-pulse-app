package es.grupo18.urbanpulse.reports.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.model.AuditEvent;
import es.grupo18.urbanpulse.audit.repository.AuditEventRepository;
import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.dto.LocationDTO;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.CreateReportRequest;
import es.grupo18.urbanpulse.reports.dto.HistoryEventDTO;
import es.grupo18.urbanpulse.reports.dto.HistoryPageDTO;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.dto.ReportPageDTO;
import es.grupo18.urbanpulse.reports.dto.ReportSummaryDTO;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.reports.repository.TrackingRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

import tools.jackson.databind.json.JsonMapper;

/**
 * Casos de uso del núcleo; permisos, cambios y auditoría se resuelven en la transacción.
 */
@Service
public class ReportService {

    private static final String RESOURCE = "REPORT";
    private final IncidentRepository incidents;
    private final ReportRepository reports;
    private final ReportAccess access;
    private final IncidentAccess incidentAccess;
    private final CategoryRepository categories;
    private final AuditEventRepository audit;
    private final TrackingRepository tracking;
    private final Clock clock;
    private final JsonMapper mapper;
    private final jakarta.persistence.EntityManager entities;

    /**
     * Reúne las dependencias de lectura y escritura transaccional.
     *
     * @param incidents      expedientes y bloqueo del padre
     * @param reports        persistencia y bloqueo de reportes
     * @param access         autorización por titularidad y ámbito
     * @param incidentAccess validación de la cuenta y de su competencia municipal
     * @param categories     clasificación vigente
     * @param tracking       selección SQL de hechos comunicables
     * @param audit          registro transaccional de los hechos del reporte
     * @param clock          reloj de negocio inyectado
     * @param mapper         serialización de la proyección que determina la ETag
     * @param entities       contexto de persistencia del agregado bloqueado
     */
    public ReportService(IncidentRepository incidents, ReportRepository reports, ReportAccess access,
            IncidentAccess incidentAccess, CategoryRepository categories, AuditEventRepository audit,
            TrackingRepository tracking, Clock clock, JsonMapper mapper, jakarta.persistence.EntityManager entities) {
        this.incidents = incidents;
        this.reports = reports;
        this.access = access;
        this.incidentAccess = incidentAccess;
        this.categories = categories;
        this.audit = audit;
        this.tracking = tracking;
        this.clock = clock;
        this.mapper = mapper;
        this.entities = entities;
    }

    /**
     * Registra exclusivamente en nombre del actor y audita en la misma transacción.
     *
     * @param actor        sujeto obtenido del JWT validado
     * @param tokenVersion versión de seguridad del JWT
     * @param request      campos admitidos para alta
     * @return detalle con UUID y versión ya persistidos
     * @throws ApiException por identidad, verificación o datos inválidos
     */
    @Transactional
    public ReportDTO create(UUID actor, long tokenVersion, CreateReportRequest request) {
        User reporter = account(actor, tokenVersion, true);
        if (request == null || request.coordinates() == null) {
            throw invalid("Las coordenadas son obligatorias.");
        }
        var location = new Location(request.coordinates().toValue());
        Instant at = clock.instant();
        var incident = incidents.save(new Incident(activeCategory(request.categoryId()), location, at));
        Report report = new Report(reporter, request.title(), request.description(), incident, location, at);
        reports.saveAndFlush(report);
        record(reporter, report, "REPORT_CREATED", report.getCreatedAt());
        return detail(report, reporter);
    }

    /**
     * Consulta solo tras revalidar cuenta y visibilidad.
     *
     * @param actor        sujeto autenticado
     * @param tokenVersion versión JWT
     * @param id           reporte
     * @return detalle mínimo autorizado
     * @throws ApiException 404 indistinguible para inexistencia o falta de titularidad
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportDTO get(UUID actor, long tokenVersion, UUID id) {
        User user = account(actor, tokenVersion, false);
        return detail(visible(user, id), user);
    }

    /**
     * Corrige solo REPORTED con precondición obligatoria y bloqueo optimista JPA. La precondición se evalúa sobre el
     * detalle actual antes de modificarlo; un cambio relacionado posterior es otra operación y tendrá otra ETag al
     * consultarlo. {@code @Version} protege además las escrituras concurrentes del propio reporte. La coordinación por
     * sí sola no autoriza la corrección.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión de seguridad
     * @param id           reporte
     * @param expectedTag  ETag fuerte interpretada por HTTP; null si no existe
     * @param request      campos presentes, con null de categoría distinto de omisión
     * @return detalle; un no-op conserva versión y no produce auditoría
     * @throws ApiException 404 sin acceso, 428 sin precondición, 412 obsoleta, 409 estado o 422 datos
     */
    @Transactional
    public ReportDTO patch(UUID actor, long tokenVersion, UUID id, String expectedTag, UpdateReportRequest request) {
        User user = account(actor, tokenVersion, true);
        Report report;
        try {
            report = access.visible(user, id, true);
        } catch (ObjectOptimisticLockingFailureException exception) {
            throw stale();
        }
        if (expectedTag == null) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "IF_MATCH_REQUIRED", "Se requiere If-Match.");
        }
        if (!expectedTag.equals(ReportETags.format(mapper, detail(report, user)))) {
            throw stale();
        }
        if (report.getStatus() != ReportStatus.REPORTED) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_REPORTED",
                    "Solo se pueden corregir reportes iniciales.");
        }
        if (request == null || !request.hasChanges()) {
            throw invalid("Debe proporcionar al menos un campo para actualizar.");
        }
        var parent = report.getIncident();
        Category category = parent.getCategory();
        boolean classificationChanged = false;
        if (request.categoryPresent()) {
            if (!editableCategory(report)) {
                throw new ApiException(HttpStatus.CONFLICT, "SHARED_CATEGORY", "La categoría ya es compartida.");
            }
            category = activeCategory(request.categoryId());
            classificationChanged = !java.util.Objects.equals(category, parent.getCategory());
        }
        Location location = request.coordinates() == null ? report.getLocation()
                : new Location(request.coordinates().toValue());
        Instant at = BusinessTime.after(clock.instant(), report.getUpdatedAt(), report.getAssociatedAt(),
                classificationChanged ? incidents.latestWorkActivity(List.of(parent.getId())) : parent.getUpdatedAt());
        boolean changed = report.correct(request.title() == null ? report.getTitle() : request.title(),
                request.description() == null ? report.getDescription() : request.description(), location, at);
        if (classificationChanged) {
            parent.classify(category, at);
        }
        if (changed || classificationChanged) {
            try {
                reports.flush();
            } catch (ObjectOptimisticLockingFailureException exception) {
                throw stale();
            }
            record(user, report, "REPORT_UPDATED", at);
        }
        return detail(report, user);
    }

    /**
     * Lista administrativamente mediante filtros tipados y parámetros enlazados.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión JWT
     * @param page         página desde 1
     * @param pageSize     tamaño de 1 a 100
     * @param status       estado opcional
     * @param incidentId   expediente opcional
     * @param createdFrom  inicio inclusivo UTC
     * @param createdTo    fin inclusivo UTC
     * @return página SQL ordenada por createdAt DESC, id DESC
     * @throws ApiException 403 sin rol global OPERATOR/ADMIN; 400 para intervalo invertido
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportPageDTO list(UUID actor, long tokenVersion, int page, int pageSize, ReportStatus status,
            UUID incidentId, Instant createdFrom, Instant createdTo) {
        if (!isStaff(account(actor, tokenVersion, false))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
        }
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "El intervalo de creación está invertido.");
        }
        return search(null, page, pageSize, status, incidentId, createdFrom, createdTo);
    }

    /**
     * Autoriza y pagina el expediente en una sola instantánea.
     *
     * @param actor        sujeto
     * @param tokenVersion versión de seguridad
     * @param id           expediente operativo
     * @param page         página
     * @param size         tamaño
     * @param status       filtro opcional
     * @return página de miembros
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportPageDTO members(UUID actor, long tokenVersion, UUID id, int page, int size, ReportStatus status) {
        User user = account(actor, tokenVersion, false);
        incidentAccess.visible(user, id, false);
        if (!isStaff(user)) {
            if (status != null && status != ReportStatus.VALIDATED) {
                PageMetadata.validate(page, size);
                return new ReportPageDTO(List.of(), new PageMetadata(page, size, 0, 0));
            }
            status = ReportStatus.VALIDATED;
        }
        return search(null, page, size, status, id, null, null);
    }

    /**
     * Lista desde SQL por titular; los roles departamentales no amplían el ámbito.
     *
     * @param actor        sujeto JWT, nunca un userId proporcionado en query
     * @param tokenVersion versión JWT
     * @param page         página desde 1
     * @param pageSize     tamaño máximo 100
     * @return solo reportes propias con totales propios
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportPageDTO mine(UUID actor, long tokenVersion, int page, int pageSize) {
        account(actor, tokenVersion, false);
        return search(actor, page, pageSize, null, null, null, null);
    }

    /**
     * Proyecta únicamente eventos públicos del recurso exacto, paginados en SQL.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión JWT
     * @param id           reporte autorizado
     * @param page         página desde 1
     * @param pageSize     máximo 100
     * @return historial ocurrido ASC, UUID ASC; nunca detalles arbitrarios de auditoría
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HistoryPageDTO history(UUID actor, long tokenVersion, UUID id, int page, int pageSize) {
        User user = account(actor, tokenVersion, false);
        Report report = visible(user, id);
        UUID reporterId = ReportAccess.canIdentifyReporter(user, report) ? report.getReporter().getId() : null;
        PageMetadata.validate(page, pageSize);
        if (report.getStatus() != ReportStatus.VALIDATED) {
            var events = audit.reportHistory(id.toString(), null, report.getAssociatedAt(),
                    PageRequest.of(page - 1, pageSize, Sort.by("occurredAt", "id")));
            return new HistoryPageDTO(events.map(event -> historyEvent(event, reporterId)).getContent(),
                    metadata(events));
        }
        var keys = tracking.tracking(id.toString(), report.getIncident().getId(), report.getAssociatedAt(),
                PageRequest.of(page - 1, pageSize));
        var byId = new java.util.HashMap<UUID, AuditEvent>();
        var auditIds = keys.stream().filter(k -> "AUDIT".equals(k.getKind())).map(k -> k.getId()).toList();
        if (!auditIds.isEmpty())
            audit.findByIdIn(auditIds).forEach(e -> byId.put(e.getId(), e));
        var events = keys.map(k -> {
            if ("AUDIT".equals(k.getKind()))
                return historyEvent(byId.get(k.getId()), reporterId);
            String summary = switch (k.getKind()) {
            case "DEPARTMENT_REFERRED" -> "Incidencia derivada.";
            case "DEPARTMENT_TRANSFERRED" -> "Incidencia transferida.";
            case "WORK_ASSIGNED" -> "Trabajo asignado.";
            case "IN_PROGRESS" -> "Trabajo en curso.";
            case "ASSIGNED_TO_DEPARTMENT" -> "Incidencia pendiente de asignación de trabajo.";
            case "RESOLVED" -> "Incidencia resuelta.";
            case "REOPENED" -> "Incidencia reabierta.";
            case "CLOSED" -> "Incidencia cerrada.";
            default -> throw new IllegalStateException("Tipo de seguimiento desconocido.");
            };
            var details = k.getDepartmentId() == null ? Map.<String, String>of()
                    : Map.of("departmentId", k.getDepartmentId().toString(), "departmentName", k.getDepartmentName());
            return new HistoryEventDTO(k.getId(), k.getKind(), k.getOccurredAt(), null, summary, details);
        });
        return new HistoryPageDTO(events.getContent(), metadata(keys));
    }

    /**
     * Revalida seguridad en base de datos; las escrituras coordinan el bloqueo con identidad.
     *
     * @param id           sujeto autenticado
     * @param tokenVersion versión de seguridad que debe seguir vigente
     * @param writing      true para bloquear el actor hasta terminar la escritura
     * @return cuenta con roles cargados
     * @throws ApiException 401 por cuenta inválida/inactiva o 403 sin verificar
     */
    private User account(UUID id, long tokenVersion, boolean writing) {
        return incidentAccess.account(id, tokenVersion, writing);
    }

    /**
     * Carga el recurso y oculta su existencia si no pertenece al solicitante sin rol global.
     *
     * @param actor cuenta previamente revalidada
     * @param id    identidad del recurso
     * @return reporte con relaciones to-one necesarias para el detalle
     * @throws ApiException 404 si no existe o no es visible
     */
    private Report visible(User actor, UUID id) {
        return access.visible(actor, id, false);
    }

    /** Solo UserRole otorga acceso transversal; nunca DepartmentMembership. */
    private static boolean isStaff(User user) {
        return IncidentAccess.isStaff(user);
    }

    /**
     * Bloquea el catálogo como sus escrituras para impedir aceptar una desactivación concurrente.
     *
     * @param id categoría solicitada, o null para desclasificar
     * @return entidad activa bloqueada, o null
     * @throws ApiException 422 si no existe o está inactiva
     */
    private Category activeCategory(UUID id) {
        if (id == null) {
            return null;
        }
        Category category = categories.findForUpdate(id)
                .orElseThrow(() -> invalid("La categoría no existe o está inactiva."));
        entities.refresh(category);
        if (!category.isActive()) {
            throw invalid("La categoría no existe o está inactiva.");
        }
        return category;
    }

    /**
     * Combina filtros mediante AND y pagina en SQL antes de proyectar los DTO.
     *
     * @param reporter   titular obligatorio para mine; null en consulta administrativa
     * @param page       página desde 1
     * @param pageSize   tamaño entre 1 y 100
     * @param status     estado opcional
     * @param incidentId filtro opcional de expediente
     * @param from       inicio UTC inclusivo o null
     * @param to         fin UTC inclusivo o null
     * @return página con orden createdAt DESC, id DESC y totales filtrados
     * @throws ApiException 400 si la página, tamaño u offset no son válidos
     */
    private ReportPageDTO search(UUID reporter, int page, int pageSize, ReportStatus status, UUID incidentId,
            Instant from, Instant to) {
        PageMetadata.validate(page, pageSize);
        Specification<Report> filter = (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (reporter != null) {
                predicates.add(builder.equal(root.get("reporter").get("id"), reporter));
            }
            if (status != null) {
                predicates.add(builder.equal(root.get("status"), status));
            }
            if (incidentId != null) {
                predicates.add(builder.equal(root.get("incident").get("id"), incidentId));
            }
            if (from != null) {
                predicates.add(builder.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(builder.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
        Page<Report> result = reports.findAll(filter,
                PageRequest.of(page - 1, pageSize, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return new ReportPageDTO(result.map(report -> {
            var parent = report.getIncident();
            boolean tracking = reporter == null || report.getStatus() == ReportStatus.VALIDATED;
            return new ReportSummaryDTO(report.getId(), parent.getId(), report.getTitle(),
                    category(parent.getCategory()), location(report), report.getStatus(),
                    tracking ? parent.getPriority() : null, report.getCreatedAt(), report.getUpdatedAt(),
                    report.getVersion());
        }).getContent(), metadata(result));
    }

    /**
     * Fuerza también el evento dentro de la transacción; cualquier fallo revierte ambos cambios.
     *
     * @param actor  autor vigente
     * @param report reporte ya insertado o actualizado
     * @param at     instante de la corrección o del alta
     * @param action acción interna CREATED/UPDATED prefijada por REPORT_
     */
    private void record(User actor, Report report, String action, Instant at) {

        audit.saveAndFlush(new AuditEvent(actor, action, RESOURCE, report.getId().toString(),
                Map.of("version", Long.toString(report.getVersion())), at));
    }

    /**
     * Construye un texto estable y una lista cerrada de detalles; nunca devuelve el mapa de auditoría.
     *
     * @param event      evento filtrado previamente por recurso y lista permitida de acciones
     * @param reporterId informante original obtenido una vez al autorizar el reporte
     * @return proyección pública con versión opcional e identidad solo del informante; no depende de roles, nombre ni
     *         actividad posteriores al evento
     */
    private HistoryEventDTO historyEvent(AuditEvent event, UUID reporterId) {
        if ("REPORT_REVIEWED".equals(event.getAction())) {
            String decision = event.getDetails().get("decision");
            String description = switch (decision == null ? "" : decision) {
            case "VALIDATE" -> "Reporte validado.";
            case "REJECT" -> "Reporte rechazado.";
            case "REQUEST_INFORMATION" -> "Información adicional solicitada.";
            default -> "Reporte revisado.";
            };
            Map<String, String> details = new java.util.HashMap<>();
            if (decision != null && List.of("VALIDATE", "REJECT", "REQUEST_INFORMATION").contains(decision)) {
                details.put("decision", decision);
                if (!"VALIDATE".equals(decision) && event.getDetails().get("reason") != null) {
                    details.put("reason", event.getDetails().get("reason"));
                }
            }
            return new HistoryEventDTO(event.getId(), "REVIEWED", event.getOccurredAt(), null, description, details);
        }
        if ("INCIDENT_PRIORITY_CHANGED".equals(event.getAction())) {
            String priority = event.getDetails().get("priority");
            Map<String, String> details = priority != null
                    && List.of("LOW", "MEDIUM", "HIGH", "CRITICAL").contains(priority) ? Map.of("priority", priority)
                            : Map.of();
            return new HistoryEventDTO(event.getId(), "PRIORITY_CHANGED", event.getOccurredAt(), null,
                    "Prioridad de la incidencia actualizada.", details);
        }
        if ("REPORT_INFORMATION_RESPONDED".equals(event.getAction())) {
            return new HistoryEventDTO(event.getId(), "INFORMATION_RESPONDED", event.getOccurredAt(),
                    reporterActor(event, reporterId), "Información adicional recibida.", Map.of());
        }
        boolean created = "REPORT_CREATED".equals(event.getAction());
        String version = event.getDetails().get("version");
        Map<String, String> details = version != null && version.matches("[0-9]{1,19}") ? Map.of("version", version)
                : Map.of();
        return new HistoryEventDTO(event.getId(), created ? "CREATED" : "UPDATED", event.getOccurredAt(),
                reporterActor(event, reporterId), created ? "Reporte registrado." : "Reporte corregido.", details);
    }

    /**
     * Expone exclusivamente al informante original en eventos ciudadanos. El actor real permanece en auditoría; su
     * relación to-one ya se carga con la página.
     *
     * @param event      evento de auditoría autorizado
     * @param reporterId identidad inmutable del informante
     * @return identidad mínima propia, o null para cualquier otro actor o ausencia
     */
    private static UserSummaryDTO reporterActor(AuditEvent event, UUID reporterId) {
        User actor = event.getActor();
        return actor != null && actor.getId().equals(reporterId) ? UserSummaryDTO.from(actor) : null;
    }

    /** Proyecta solo datos de negocio autorizados y reutiliza DTO de catálogos. */
    private static ReportDTO detail(Report r, User user) {
        boolean staff = isStaff(user);
        var i = r.getIncident();
        boolean tracking = staff || r.getStatus() == ReportStatus.VALIDATED;
        var d = tracking ? i.getAssignedDepartment() : null;
        return new ReportDTO(r.getId(), i.getId(), r.getTitle(), r.getDescription(),
                ReportAccess.canIdentifyReporter(user, r) ? UserSummaryDTO.from(r.getReporter()) : null,
                category(i.getCategory()), location(r), r.getStatus(), tracking ? i.getPriority() : null,
                DepartmentSummaryDTO.from(d), r.getCreatedAt(), r.getUpdatedAt(), tracking ? i.getStatus() : null,
                tracking ? i.getValidatedReportCount() : null, staff || editableCategory(r) ? i.getVersion() : null,
                r.getAssociatedAt(), r.getVersion(), tracking ? i.getResolvedAt() : null,
                tracking ? i.getClosedAt() : null);
    }

    /** @return si la precondición del formulario puede incluir la versión de su expediente exclusivo */
    private static boolean editableCategory(Report r) {
        var i = r.getIncident();
        return r.getStatus() == ReportStatus.REPORTED && r.getAssociatedAt().equals(r.getCreatedAt())
                && i.getReportCount() <= 1 && i.getMergedInto() == null && i.getStatus() == IncidentStatus.PENDING;
    }

    /** @return contrato existente de Category, conservando description:null */
    private static CategoryResponse category(Category c) {
        return c == null ? null : new CategoryResponse(c.getId(), c.getName(), c.getDescription(), c.isActive());
    }

    /** @return localización sin enriquecimientos ficticios */
    private static LocationDTO location(Report i) {
        return new LocationDTO(CoordinatesDTO.from(i.getLocation().getCoordinates()));
    }

    /** @return metadatos compartidos con los totales de la consulta */
    private static PageMetadata metadata(Page<?> page) {
        return new PageMetadata(page.getNumber() + 1, page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    /**
     * @return conflicto de precondición, también para carreras detectadas al flush
     */
    private static ApiException stale() {
        return new ApiException(HttpStatus.PRECONDITION_FAILED, "REPORT_VERSION_MISMATCH",
                "La versión del reporte ha cambiado.");
    }

    /** @return error público de validación sin datos internos */
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", message);
    }
}
