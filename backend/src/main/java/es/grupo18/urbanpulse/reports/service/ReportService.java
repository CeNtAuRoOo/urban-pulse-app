package es.grupo18.urbanpulse.reports.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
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
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.dto.ReportSummaryDTO;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.reports.repository.ReportRow;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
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
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;
    private final Clock clock;
    private final JsonMapper mapper;
    private final CursorCodec cursors;
    private final jakarta.persistence.EntityManager entities;

    /**
     * Reúne las dependencias de lectura y escritura transaccional.
     *
     * @param incidents      expedientes y bloqueo del padre
     * @param reports        persistencia y bloqueo de reportes
     * @param access         autorización por titularidad y ámbito
     * @param incidentAccess validación de la cuenta y de su competencia municipal
     * @param categories     clasificación vigente
     * @param clock          reloj de negocio inyectado
     * @param mapper         serialización de la proyección que determina la ETag
     * @param cursors        continuaciones vinculadas a la cuenta titular
     * @param recorder       auditoría transaccional
     * @param entities       contexto de persistencia del agregado bloqueado
     */
    public ReportService(IncidentRepository incidents, ReportRepository reports, ReportAccess access,
            IncidentAccess incidentAccess, CategoryRepository categories, Clock clock, JsonMapper mapper,
            jakarta.persistence.EntityManager entities, es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder,
            CursorCodec cursors) {
        this.cursors = cursors;
        this.recorder = recorder;
        this.incidents = incidents;
        this.reports = reports;
        this.access = access;
        this.incidentAccess = incidentAccess;
        this.categories = categories;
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
        var creation = new java.util.HashMap<String, String>();
        creation.put("version", Long.toString(incident.getVersion()));
        if (incident.getCategory() != null)
            creation.put("categoryId", incident.getCategory().getId().toString());
        recorder.record("INCIDENT_CREATED", "INCIDENT", incident.getId(), actor, null, incident.getId(),
                incident.getCreatedAt(), creation);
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
        UUID previousCategoryId = category == null ? null : category.getId();
        boolean classificationChanged = false;
        if (request.categoryPresent()) {
            if (!editableCategory(report)) {
                throw new ApiException(HttpStatus.CONFLICT, "SHARED_CATEGORY", "La categoría ya es compartida.");
            }
            category = activeCategory(request.categoryId());
            classificationChanged = !Objects.equals(previousCategoryId, category == null ? null : category.getId());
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
            CatalogChanges.classification(recorder, parent.getId(), parent.getVersion(), previousCategoryId,
                    category == null ? null : category.getId(), actor, at);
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
    public OffsetPage<ReportSummaryDTO> list(UUID actor, long tokenVersion, int page, int pageSize, ReportStatus status,
            UUID incidentId, Instant createdFrom, Instant createdTo) {
        if (!isStaff(account(actor, tokenVersion, false))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
        }
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "El intervalo de creación está invertido.");
        }
        return search(page, pageSize, status, incidentId, BusinessTime.lowerBound(createdFrom),
                BusinessTime.upperBound(createdTo));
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
    public OffsetPage<ReportSummaryDTO> members(UUID actor, long tokenVersion, UUID id, int page, int size,
            ReportStatus status) {
        User user = account(actor, tokenVersion, false);
        incidentAccess.visible(user, id, false);
        if (!isStaff(user)) {
            if (status != null && status != ReportStatus.VALIDATED) {
                PageMetadata.validate(page, size);
                return new OffsetPage<>(List.of(), new PageMetadata(page, size, 0, 0));
            }
            status = ReportStatus.VALIDATED;
        }
        return search(page, size, status, id, null, null);
    }

    /**
     * El titular solo ve la prioridad de su expediente cuando su reporte está validado.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión de la sesión
     * @param cursor       continuación opaca de los reportes de este titular
     * @param pageSize     tamaño máximo 100
     * @return tramo propio con orden de alta e identificador descendentes
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPage<ReportSummaryDTO> mine(UUID actor, long tokenVersion, String cursor, int pageSize) {
        account(actor, tokenVersion, false);
        var window = cursors.open(cursor, pageSize, "reports/mine/createdAt:desc,id:desc", actor);
        var rows = reports.mine(actor, window.at(), window.id(), Limit.of(window.limit()));
        return window.page(rows, row -> row.createdAt(), row -> row.id()).map(row -> summary(row, true));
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

    /** Un solo filtro para contenido y total, con la visibilidad ya acotada por el llamador. */
    private OffsetPage<ReportSummaryDTO> search(int page, int pageSize, ReportStatus status, UUID incidentId,
            Instant from, Instant to) {
        PageMetadata.validate(page, pageSize);
        var rows = reports.directory(status, incidentId, from, to, PageRequest.of(page - 1, pageSize));
        return OffsetPage.from(rows.map(row -> summary(row, false)));
    }

    private static ReportSummaryDTO summary(ReportRow row, boolean personal) {
        boolean tracking = !personal || row.status() == ReportStatus.VALIDATED;
        return new ReportSummaryDTO(row.id(), row.incidentId(), row.title(), CategoryResponse.from(row.category()),
                new LocationDTO(CoordinatesDTO.from(row.location().getCoordinates())), row.status(),
                tracking ? row.priority() : null, row.createdAt(), row.updatedAt(), row.version());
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

        recorder.record(action, RESOURCE, report.getId(), actor.getId(), report.getId(), report.getIncident().getId(),
                at, Map.of("version", Long.toString(report.getVersion())));
    }

    /** Proyecta solo datos de negocio autorizados y reutiliza DTO de catálogos. */
    private static ReportDTO detail(Report r, User user) {
        boolean staff = isStaff(user);
        var i = r.getIncident();
        boolean tracking = staff || r.getStatus() == ReportStatus.VALIDATED;
        var d = tracking ? i.getAssignedDepartment() : null;
        return new ReportDTO(r.getId(), i.getId(), r.getTitle(), r.getDescription(),
                ReportAccess.canIdentifyReporter(user, r) ? UserSummaryDTO.from(r.getReporter()) : null,
                CategoryResponse.from(i.getCategory()), location(r), r.getStatus(), tracking ? i.getPriority() : null,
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

    /** @return localización sin enriquecimientos ficticios */
    private static LocationDTO location(Report i) {
        return new LocationDTO(CoordinatesDTO.from(i.getLocation().getCoordinates()));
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
