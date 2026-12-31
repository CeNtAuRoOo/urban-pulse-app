package es.grupo18.urbanpulse.organization.service;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.DepartmentResponse;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.model.CatalogFields;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.security.AccountAccess;

/**
 * Administración transaccional del catálogo municipal con normalización y control de concurrencia.
 */
@Service
public class DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final UserRepository users;

    private final Clock clock;
    private final AuditRecorder recorder;

    /**
     * Configura la persistencia compartida con Invitaciones.
     *
     * @param clock                reloj de negocio de la escritura
     * @param recorder             registro transaccional de cambios
     * @param users                bloqueo transaccional de organización
     * @param departmentRepository repositorio único de departamentos
     */
    public DepartmentService(DepartmentRepository departmentRepository, UserRepository users, Clock clock,
            AuditRecorder recorder) {
        this.clock = clock;
        this.recorder = recorder;
        this.users = users;
        this.departmentRepository = departmentRepository;
    }

    /**
     * Lee las unidades y el total exacto sobre la misma instantánea del filtro.
     *
     * @param active   si se omite incluye activos e inactivos
     * @param page     número de página desde uno
     * @param pageSize tamaño de 1 a 100
     * @return resultados ordenados por nombre e identidad y total del mismo filtro
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OffsetPage<DepartmentResponse> findAll(Boolean active, int page, int pageSize) {
        PageMetadata.validate(page, pageSize);
        return OffsetPage
                .from(departmentRepository.search(active, PageRequest.of(page - 1, pageSize)).map(this::toResponse));
    }

    /**
     * Obtiene la proyección de una unidad por su identidad estable.
     *
     * @param id UUID de departamento
     * @return datos de negocio sin las fechas internas
     * @throws DepartmentNotFoundException si no existe
     */
    @Transactional(readOnly = true)
    public DepartmentResponse findById(UUID id) {
        return toResponse(findEntity(id));
    }

    /**
     * Normaliza nombre y código y persiste una unidad en una única transacción.
     *
     * @param actor   administrador autenticado
     * @param version versión de credencial comprobada bajo bloqueo
     * @param request alta validada; active omitido o null equivale a true
     * @return unidad persistida con UUIDv7
     * @throws DuplicateDepartmentException si nombre o código ya están ocupados
     * @throws InvalidDepartmentException   si la longitud del nombre normalizado no es válida
     */
    @Transactional
    public DepartmentResponse create(UUID actor, long version, CreateDepartmentRequest request) {
        var admin = AccountAccess.administrator(users, actor, version, true);
        var fields = fields(request.name(), request.code(), request.description());
        assertUnique(fields.name(), fields.code(), null);

        Department department = new Department(fields, request.active() == null || request.active(), clock.instant());
        var result = persist(department);
        recorder.record("DEPARTMENT_CREATED", "DEPARTMENT", result.id(), admin.getId(), null, null,
                department.getUpdatedAt(), java.util.Map.of("active", String.valueOf(result.active())));
        return result;
    }

    /**
     * Bloquea la unidad hasta finalizar la transacción para conservar cambios concurrentes y coordinarse con
     * Invitaciones.
     *
     * @param actor   administrador autenticado
     * @param version versión de credencial comprobada bajo bloqueo
     * @param id      UUID de departamento
     * @param request parche validado; null en la representación Java significa campo omitido
     * @return proyección actualizada; desactivar conserva historial y pertenencias
     * @throws DepartmentNotFoundException  si no existe
     * @throws DuplicateDepartmentException si el nombre o código está ocupado por otra unidad
     */
    @Transactional
    public DepartmentResponse patch(UUID actor, long version, UUID id, PatchDepartmentRequest request) {
        if (request.active() != null) {
            users.lockAccountAdministration();
        }
        var admin = AccountAccess.administrator(users, actor, version, true);
        Department department = departmentRepository.findForUpdate(id).orElseThrow(DepartmentNotFoundException::new);
        var before = toResponse(department);
        var fields = fields(Objects.requireNonNullElse(request.name(), department.getName()),
                Objects.requireNonNullElse(request.code(), department.getCode()),
                request.description() == null ? department.getDescription() : request.description());
        assertUnique(fields.name(), fields.code(), id);

        boolean active = Objects.requireNonNullElse(request.active(), department.isActive());
        if (!active && department.isActive() && departmentRepository.hasOpenIncidents(id)) {
            throw new ApiException(HttpStatus.CONFLICT, "DEPARTMENT_HAS_OPEN_INCIDENTS",
                    "El departamento tiene incidencias abiertas.");
        }
        if (!department.update(fields, active, clock.instant()))
            return before;
        var result = persist(department);
        recorder.record("DEPARTMENT_UPDATED", "DEPARTMENT", id, admin.getId(), null, null, department.getUpdatedAt(),
                CatalogChanges.details(before.active(), result.active(), !before.name().equals(result.name()),
                        !before.code().equals(result.code()),
                        !Objects.equals(before.description(), result.description())));
        return result;
    }

    /**
     * Fuerza el flush para detectar carreras SQL; solo traduce 23505 de los dos índices conocidos a
     * DuplicateDepartmentException.
     *
     * @param department entidad que se guarda
     * @return proyección persistida
     * @throws DuplicateDepartmentException    si un índice único conocido detecta una carrera
     * @throws DataIntegrityViolationException para las demás infracciones de integridad
     */
    private DepartmentResponse persist(Department department) {
        try {
            return toResponse(departmentRepository.saveAndFlush(department));
        } catch (DataIntegrityViolationException exception) {
            if (UniqueViolation.matches(exception, "uk_departments_name_normalized",
                    "uk_departments_code_normalized")) {
                throw new DuplicateDepartmentException();
            }
            throw exception;
        }
    }

    /**
     * Resuelve una entidad sin solicitar bloqueo de escritura; lanza DepartmentNotFoundException si no existe.
     *
     * @param id UUID solicitado
     * @return entidad existente
     * @throws DepartmentNotFoundException si no existe la unidad
     */
    private Department findEntity(UUID id) {
        return departmentRepository.findById(id).orElseThrow(DepartmentNotFoundException::new);
    }

    /**
     * Detecta duplicados anticipadamente; los índices SQL siguen protegiendo las carreras concurrentes.
     *
     * @param name nombre normalizado
     * @param code código normalizado
     * @param id   unidad excluida, o null durante el alta
     * @throws DuplicateDepartmentException si otra unidad ocupa el nombre o código
     */
    private void assertUnique(String name, String code, UUID id) {
        boolean duplicatedName = id == null ? departmentRepository.existsByNameIgnoreCase(name)
                : departmentRepository.existsByNameIgnoreCaseAndIdNot(name, id);
        if (duplicatedName) {
            throw new DuplicateDepartmentException();
        }

        boolean duplicatedCode = id == null ? departmentRepository.existsByCodeIgnoreCase(code)
                : departmentRepository.existsByCodeIgnoreCaseAndIdNot(code, id);
        if (duplicatedCode) {
            throw new DuplicateDepartmentException();
        }
    }

    /** Aplica las reglas comunes de catálogo y conserva el error público del departamento. */
    private static CatalogFields fields(String name, String code, String description) {
        try {
            return new CatalogFields(name, code, description);
        } catch (IllegalArgumentException ex) {
            throw new InvalidDepartmentException(ex.getMessage());
        }
    }

    /**
     * Separa el contrato público de JPA y de sus fechas internas.
     *
     * @param department entidad persistida
     * @return proyección pública
     */
    private DepartmentResponse toResponse(Department department) {
        return new DepartmentResponse(department.getId(), department.getName(), department.getCode(),
                department.getDescription(), department.isActive());
    }
}
