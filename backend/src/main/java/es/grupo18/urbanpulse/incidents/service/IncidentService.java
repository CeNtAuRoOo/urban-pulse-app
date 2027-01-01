package es.grupo18.urbanpulse.incidents.service;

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
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.dto.IncidentDTO.CurrentAssignment;
import es.grupo18.urbanpulse.incidents.dto.LocationDTO;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.repository.OperationalRepository;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * Consulta el detalle y las bandejas de expedientes con los permisos vigentes en la misma instantánea.
 */
@Service
@RequiredArgsConstructor
public class IncidentService {

    private final IncidentRepository incidents;
    private final IncidentAccess access;
    private final JdbcClient sql;
    private final IncidentVisibility visibility;
    private final OperationalRepository operational;

    /**
     * Revalida los permisos y carga los detalles en bloque después de paginar la selección.
     *
     * @param actor   sujeto autenticado
     * @param version versión de seguridad
     * @param number  página desde uno
     * @param size    número de filas
     * @param filters filtros del panel
     * @param sort    orden opcional
     * @return expedientes del ámbito operativo combinado
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
    public OffsetPage<IncidentDTO> dashboard(UUID actor, long version, int number, int size,
            OperationalFilters filters, String sort) {
        var scope = visibility.operational(actor, version);
        filters.validate();
        PageMetadata.validate(number, size);
        IncidentDirectory.validateSort(sort);
        return page(operational.directory(scope, filters, PageRequest.of(number - 1, size), sort), scope.global());
    }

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
     * Consulta la bandeja global o de coordinación sobre la misma instantánea que los permisos y el total.
     *
     * @param actor        cuenta autenticada
     * @param tokenVersion versión de seguridad
     * @param page         número de página desde uno
     * @param pageSize     tamaño de la página
     * @param query        filtros y ámbito definidos por la operación
     * @return incidencias en orden determinista, con prioridad ausente al final cuando se ordena por prioridad
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OffsetPage<IncidentDTO> directory(UUID actor, long tokenVersion, int page, int pageSize,
            IncidentDirectory query) {
        User user = account(actor, tokenVersion, false);
        if (!query.departmental() && !isStaff(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
        }
        var f = query.filters();
        query.validate();
        PageMetadata.validate(page, pageSize);
        var keys = incidents.directory(actor, query.departmental(), f.departmentId(), query.unassigned(),
                query.reviewComplete(), query.readyForRouting(), f.status() == null ? null : f.status().name(),
                f.priority() == null ? null : f.priority().name(), f.categoryId(),
                BusinessTime.lowerBound(f.createdFrom()), BusinessTime.upperBound(f.createdTo()),
                f.sort() == null ? "" : f.sort(), PageRequest.of(page - 1, pageSize));
        return page(keys, !query.departmental());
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
    public OffsetPage<IncidentDTO> assigned(UUID actor, long version, int page, int size, UUID department,
            IncidentStatus status, IncidentPriority priority, Boolean accepted, String sort) {
        account(actor, version, false);
        PageMetadata.validate(page, size);
        IncidentDirectory.validateSort(sort);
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
    private OffsetPage<IncidentDTO> page(Page<UUID> keys, boolean global) {
        var work = summaries(keys.getContent());
        var rows = new java.util.HashMap<UUID, Incident>();
        if (keys.hasContent())
            incidents.findByIdIn(keys.getContent()).forEach(i -> rows.put(i.getId(), i));
        return OffsetPage.from(keys.map(id -> detail(rows.get(id), global, work.get(id))));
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
                i.getValidatedReportCount(), CategoryResponse.from(i.getCategory()), location(i), i.getStatus(),
                i.getPriority(), DepartmentSummaryDTO.from(d), i.getCreatedAt(), i.getUpdatedAt(), i.getResolvedAt(),
                i.getClosedAt(), i.getVersion(), work);
    }

    /** @return localización sin enriquecimientos ficticios */
    private static LocationDTO location(Incident i) {
        return new LocationDTO(CoordinatesDTO.from(i.getLocation().getCoordinates()));
    }

}
