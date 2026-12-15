package es.grupo18.urbanpulse.organization.service;

import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.hibernate.exception.ConstraintViolationException;

import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.DepartmentResponse;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.model.CatalogFields;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;

/**
 * Administración transaccional del catálogo municipal con normalización y control de concurrencia.
 */
@Service
public class DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final UserRepository users;

    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    /**
     * Configura la persistencia compartida con Invitaciones.
     *
     * @param recorder registro transaccional de cambios
     * @param users                bloqueo transaccional de organización
     * @param departmentRepository repositorio único de departamentos
     */
    public DepartmentService(DepartmentRepository departmentRepository, UserRepository users,
            es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder) {
        this.recorder = recorder;
        this.users = users;
        this.departmentRepository = departmentRepository;
    }

    /**
     * Consulta el catálogo completo, incluidas unidades inactivas.
     *
     * @return proyecciones ordenadas por nombre según la collation de PostgreSQL
     */
    @Transactional(readOnly = true)
    public List<DepartmentResponse> findAll() {
        return departmentRepository.findAllByOrderByNameAsc().stream().map(this::toResponse).toList();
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
     * @param request alta validada; active omitido o null equivale a true
     * @return unidad persistida con UUIDv7
     * @throws DuplicateDepartmentException si nombre o código ya están ocupados
     * @throws InvalidDepartmentException   si la longitud del nombre normalizado no es válida
     */
    @Transactional
    public DepartmentResponse create(CreateDepartmentRequest request) {
        var fields = fields(request.name(), request.code(), request.description());
        assertUnique(fields.name(), fields.code(), null);

        Department department = new Department(fields, request.active() == null || request.active());
        var result = persist(department);
        recorder.record("DEPARTMENT_CREATED", "DEPARTMENT", result.id(), recorder.currentActor(), null, null,
                department.getUpdatedAt(), java.util.Map.of("active", String.valueOf(result.active())));
        return result;
    }

    /**
     * Bloquea la unidad hasta finalizar la transacción para conservar cambios concurrentes y coordinarse con
     * Invitaciones.
     *
     * @param id      UUID de departamento
     * @param request parche validado; null en la representación Java significa campo omitido
     * @return proyección actualizada; desactivar conserva historial y pertenencias
     * @throws DepartmentNotFoundException  si no existe
     * @throws DuplicateDepartmentException si el nombre o código está ocupado por otra unidad
     */
    @Transactional
    public DepartmentResponse patch(UUID id, PatchDepartmentRequest request) {
        if (request.active() != null) {
            users.lockAccountAdministration();
        }
        Department department = departmentRepository.findForUpdate(id)
                .orElseThrow(() -> new DepartmentNotFoundException(id));
        var before = toResponse(department);
        var fields = fields(Objects.requireNonNullElse(request.name(), department.getName()),
                Objects.requireNonNullElse(request.code(), department.getCode()),
                request.description() == null ? department.getDescription() : request.description());
        assertUnique(fields.name(), fields.code(), id);

        department.setName(fields.name());
        department.setCode(fields.code());
        department.setDescription(fields.description());
        if (request.active() != null) {
            if (!request.active() && department.isActive() && departmentRepository.hasOpenIncidents(id)) {
                throw new es.grupo18.urbanpulse.shared.error.ApiException(org.springframework.http.HttpStatus.CONFLICT,
                        "DEPARTMENT_HAS_OPEN_INCIDENTS", "El departamento tiene incidencias abiertas.");
            }
            department.setActive(request.active());
        }
        var result = persist(department);
        if (!result.equals(before)) {
            recorder.record("DEPARTMENT_UPDATED", "DEPARTMENT", id, recorder.currentActor(), null, null, department.getUpdatedAt(),
                    CatalogChanges.details(before.active(), result.active(), !before.name().equals(result.name()),
                            !before.code().equals(result.code()), !java.util.Objects.equals(before.description(), result.description())));
        }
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
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation && "23505".equals(violation.getSQLState())
                        && Set.of("uk_departments_name_normalized", "uk_departments_code_normalized")
                                .contains(violation.getConstraintName() == null ? "" : violation.getConstraintName())) {
                    throw new DuplicateDepartmentException("nombre o código", "indicado");
                }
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
        return departmentRepository.findById(id).orElseThrow(() -> new DepartmentNotFoundException(id));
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
            throw new DuplicateDepartmentException("nombre", name);
        }

        boolean duplicatedCode = id == null ? departmentRepository.existsByCodeIgnoreCase(code)
                : departmentRepository.existsByCodeIgnoreCaseAndIdNot(code, id);
        if (duplicatedCode) {
            throw new DuplicateDepartmentException("código", code);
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
