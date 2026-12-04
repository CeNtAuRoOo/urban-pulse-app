package es.grupo18.urbanpulse.incidents.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.dto.IncidentDTO.CurrentAssignment;
import es.grupo18.urbanpulse.incidents.dto.IncidentPageDTO;
import es.grupo18.urbanpulse.incidents.dto.LocationDTO;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/**
 * Consulta el detalle y las bandejas de expedientes con los permisos vigentes en la misma instantánea.
 */
@Service
@RequiredArgsConstructor
public class IncidentService {

    private final IncidentRepository incidents;
    private final IncidentAccess access;
    private final JdbcClient sql;

    /**
     * Consulta solo tras revalidar cuenta y visibilidad.
     *
     * @param actor        sujeto autenticado
     * @param tokenVersion versión JWT
     * @param id           incidencia
     * @return detalle mínimo autorizado
     * @throws ApiException 404 si el expediente no existe o la cuenta carece de ámbito operativo
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentDTO get(UUID actor, long tokenVersion, UUID id) {
        User user = account(actor, tokenVersion, false);
        var parent = access.visible(user, id, false);
        return detail(parent, isStaff(user), summaries(List.of(id)).get(id));
    }

    /**
     * Lista administrativamente mediante filtros tipados y parámetros enlazados.
     *
     * @param actor        sujeto JWT
     * @param tokenVersion versión JWT
     * @param page         página desde 1
     * @param pageSize     tamaño de 1 a 100
     * @param status       estado opcional
     * @param categoryId   categoría opcional, incluidas históricas inactivas
     * @param createdFrom  inicio inclusivo UTC
     * @param createdTo    fin inclusivo UTC
     * @return página SQL ordenada por createdAt DESC, id DESC
     * @throws ApiException 403 sin rol global OPERATOR/ADMIN; 400 para intervalo invertido
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentPageDTO list(UUID actor, long tokenVersion, int page, int pageSize, IncidentStatus status,
            UUID categoryId, Instant createdFrom, Instant createdTo) {
        return list(actor, tokenVersion, page, pageSize, status, categoryId, createdFrom, createdTo, null, null);
    }

    /**
     * Consulta administrativa con prioridad funcional y nulos siempre al final.
     *
     * @param actor        sujeto
     * @param tokenVersion versión JWT
     * @param page         página
     * @param pageSize     tamaño
     * @param status       estado
     * @param categoryId   categoría
     * @param createdFrom  inicio
     * @param createdTo    fin
     * @param priority     nivel exacto opcional
     * @param sort         null, priority,asc o priority,desc
     * @return página calculada en SQL, con desempate createdAt DESC e id DESC
     * @throws ApiException 400 por orden no admitido, 403 sin rol global
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentPageDTO list(UUID actor, long tokenVersion, int page, int pageSize, IncidentStatus status,
            UUID categoryId, Instant createdFrom, Instant createdTo, IncidentPriority priority, String sort) {
        return directory(actor, tokenVersion, page, pageSize, status, categoryId, createdFrom, createdTo, priority,
                sort, false, null, null, false, false);
    }

    /**
     * Consulta la bandeja global o departamental filtrando antes de paginar.
     *
     * @param actor        cuenta autenticada
     * @param tokenVersion versión de seguridad del token
     * @param page         página desde uno
     * @param pageSize     tamaño de página
     * @param status       estado operativo opcional
     * @param categoryId   categoría opcional
     * @param createdFrom  inicio inclusivo UTC
     * @param createdTo    fin inclusivo UTC
     * @param priority     prioridad exacta opcional
     * @param sort         orden solicitado
     * @param departmentId departamento objetivo opcional
     * @param departmental aplica el ámbito de coordinación actual
     * @param unassigned   true sin departamento, false con departamento y null sin filtro
     * @param complete     exige revisión completada con algún validado
     * @param ready        exige preparación para que el actor derive
     * @return página y total con el mismo predicado de autorización
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentPageDTO directory(UUID actor, long tokenVersion, int page, int pageSize, IncidentStatus status,
            UUID categoryId, Instant createdFrom, Instant createdTo, IncidentPriority priority, String sort,
            boolean departmental, UUID departmentId, Boolean unassigned, boolean complete, boolean ready) {
        User user = account(actor, tokenVersion, false);
        if (!departmental && !isStaff(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
        }
        if (departmentId != null && unassigned != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "Filtros departamentales incompatibles.");
        }
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "El intervalo de creación está invertido.");
        }
        if (sort != null && !List.of("priority,asc", "priority,desc").contains(sort)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Orden no admitido.");
        }
        PageMetadata.validate(page, pageSize);
        var keys = incidents.directory(actor, departmental, departmentId, unassigned, complete, ready,
                status == null ? null : status.name(), priority == null ? null : priority.name(), categoryId,
                createdFrom, createdTo, sort == null ? "" : sort, PageRequest.of(page - 1, pageSize));
        return page(keys, !departmental);
    }

    /**
     * Bandeja estrictamente técnica, incluso para cuentas con roles globales.
     *
     * @param actor      cuenta autenticada
     * @param version    versión de seguridad
     * @param page       número de página desde uno
     * @param size       máximo de filas
     * @param department departamento responsable
     * @param status     estado opcional
     * @param priority   prioridad opcional
     * @param accepted   filtro de aceptación
     * @param sort       orden de prioridad
     * @return página limitada al ámbito técnico
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentPageDTO assigned(UUID actor, long version, int page, int size, UUID department,
            IncidentStatus status, IncidentPriority priority, Boolean accepted, String sort) {
        account(actor, version, false);
        PageMetadata.validate(page, size);
        if (sort != null && !List.of("priority,asc", "priority,desc").contains(sort))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Orden no admitido.");
        return page(incidents.assigned(actor, department, status == null ? null : status.name(),
                priority == null ? null : priority.name(), accepted, sort == null ? "" : sort,
                PageRequest.of(page - 1, size)), false);
    }

    /** Carga todos los resúmenes de una página sin recuperar motivos ni actores. */
    private Map<UUID, CurrentAssignment> summaries(List<UUID> keys) {
        if (keys.isEmpty())
            return Map.of();
        return sql.sql("""
                select id,incident_id,team_id,department_membership_id,assigned_at,accepted_at,
                       accepted_at is not null as accepted
                from assignments where incident_id in (:ids) and ended_at is null
                """).param("ids", keys).query(CurrentAssignment.class).list().stream()
                .collect(Collectors.toMap(a -> java.util.Objects.requireNonNull(a).incidentId(), Function.identity()));
    }

    /** Conserva el orden SQL de las claves al combinar las dos cargas por lote. */
    private IncidentPageDTO page(Page<UUID> keys, boolean global) {
        var work = summaries(keys.getContent());
        var rows = new java.util.HashMap<UUID, Incident>();
        if (keys.hasContent())
            incidents.findByIdIn(keys.getContent()).forEach(i -> rows.put(i.getId(), i));
        return new IncidentPageDTO(keys.map(id -> detail(rows.get(id), global, work.get(id))).getContent(),
                metadata(keys));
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
        return access.account(id, tokenVersion, writing);
    }

    /** Solo UserRole otorga acceso transversal; nunca DepartmentMembership. */
    private static boolean isStaff(User user) {
        return IncidentAccess.isStaff(user);
    }

    /**
     * Proyecta el expediente según el ámbito de lectura ya comprobado.
     *
     * @param i      expediente operativo visible
     * @param global permite incluir el total de reportes de todos los estados
     * @return expediente con sus recuentos autorizados
     */
    public static IncidentDTO detail(Incident i, boolean global) {
        return detail(i, global, null);
    }

    /** Proyección sin datos de los informantes. */
    private static IncidentDTO detail(Incident i, boolean global, CurrentAssignment work) {
        var d = i.getAssignedDepartment();
        return new IncidentDTO(i.getId(), "Incidencia " + i.getId(), global ? i.getReportCount() : null,
                i.getValidatedReportCount(), category(i.getCategory()), location(i), i.getStatus(), i.getPriority(),
                DepartmentSummaryDTO.from(d), i.getCreatedAt(), i.getUpdatedAt(), i.getResolvedAt(), i.getClosedAt(),
                i.getVersion(), work);
    }

    /** @return contrato existente de Category, conservando description:null */
    private static CategoryResponse category(Category c) {
        return c == null ? null : new CategoryResponse(c.getId(), c.getName(), c.getDescription(), c.isActive());
    }

    /** @return localización sin enriquecimientos ficticios */
    private static LocationDTO location(Incident i) {
        return new LocationDTO(CoordinatesDTO.from(i.getLocation().getCoordinates()));
    }

    /** @return metadatos compartidos con los totales de la consulta */
    private static PageMetadata metadata(Page<?> page) {
        return new PageMetadata(page.getNumber() + 1, page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

}
