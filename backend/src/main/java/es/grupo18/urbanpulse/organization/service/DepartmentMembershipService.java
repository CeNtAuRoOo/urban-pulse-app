package es.grupo18.urbanpulse.organization.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.identity.model.Role;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.RoleRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.model.DepartmentMembership;
import es.grupo18.urbanpulse.organization.repository.DepartmentMembershipRepository;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * Alta de permisos departamentales. Cada incorporación crea un episodio nuevo y conserva el historial y delega en
 * PostgreSQL la garantía definitiva de que no existan duplicados activos.
 */
@Service
@RequiredArgsConstructor
public class DepartmentMembershipService {

    /**
     * Repositorio utilizado para consultar los usuarios que se adscriben.
     */
    private final UserRepository users;

    /**
     * Repositorio utilizado para consultar los departamentos de destino.
     */
    private final DepartmentRepository departments;

    /**
     * Repositorio utilizado para consultar los roles del catálogo.
     */
    private final RoleRepository roles;

    /**
     * Persistencia de altas e historial de episodios.
     */
    private final DepartmentMembershipRepository memberships;
    private final Clock clock;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    /**
     * Crea una nueva pertenencia departamental activa. Solo admite roles departamentales, departamentos activos y
     * cuentas activas verificadas. Tras adquirir el bloqueo de organización, bloquea el usuario y después el
     * departamento, igual que el canje de Invitaciones; ambos comparten el índice único parcial.
     *
     * @param actor        responsable explícito del alta interna, null para una operación del sistema
     * @param userId       identificador del usuario que se adscribe
     * @param departmentId identificador del departamento de destino
     * @param roleCode     código del rol departamental que se asigna
     * @return pertenencia departamental persistida
     * @throws EntityNotFoundException si no existe el usuario, departamento o rol
     * @throws ApiException            si la cuenta no está activa/verificada, el departamento está inactivo, el rol no
     *                                 es departamental o ya existe la pertenencia activa
     */
    @Transactional
    public DepartmentMembership assign(UUID actor, UUID userId, UUID departmentId, RoleCode roleCode) {
        if (roleCode == null || !roleCode.isDepartmental()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "DEPARTMENT_ROLE_REQUIRED",
                    "La pertenencia debe utilizar un rol de ámbito departamental.");
        }

        users.lockAccountAdministration();
        User user = users.findForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado."));
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, "USER_INACTIVE",
                    "No se puede asignar una pertenencia a una cuenta inactiva.");
        }

        if (!user.isEmailVerified()) {
            throw new ApiException(HttpStatus.CONFLICT, "USER_EMAIL_NOT_VERIFIED",
                    "La cuenta debe verificar su correo antes de recibir una pertenencia.");
        }

        var department = departments.findForUpdate(departmentId)
                .orElseThrow(() -> new EntityNotFoundException("Departamento no encontrado."));
        if (!department.isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, "DEPARTMENT_INACTIVE",
                    "No se puede asignar una pertenencia a un departamento inactivo.");
        }

        Role role = roles.findById(roleCode).orElseThrow(() -> new EntityNotFoundException("Rol no encontrado."));

        var at = openingTime(user, department, roleCode, clock.instant());
        return open(actor, user, department, role, at, this::duplicateMembership);
    }

    /**
     * Calcula una incorporación posterior al alta de los padres y a la última baja del mismo permiso. El canje debe
     * volver a contrastar este instante con el vencimiento antes de llamar a {@link #open}.
     *
     * @param user       cuenta bloqueada
     * @param department departamento bloqueado
     * @param role       permiso departamental
     * @param observed   lectura del reloj después de obtener los bloqueos
     * @return fecha efectiva a microsegundos
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Instant openingTime(User user, Department department, RoleCode role, Instant observed) {
        Instant first = BusinessTime.after(observed, user.getCreatedAt(), department.getCreatedAt());
        return memberships.lastEnd(user.getId(), department.getId(), role)
                .map(previous -> BusinessTime.after(first, previous)).orElse(first);
    }

    /**
     * Crea un episodio nuevo, sin reabrir adscripciones anteriores. El llamador mantiene los bloqueos de organización,
     * cuenta y departamento hasta confirmar también los demás hechos de la operación.
     *
     * @param actor      responsable del alta, null solo para el sistema
     * @param user       cuenta habilitada y verificada
     * @param department unidad activa
     * @param role       permiso departamental
     * @param joinedAt   instante calculado por {@link #openingTime} y admitido por el llamador
     * @param duplicate  error de dominio específico de alta o canje
     * @return episodio insertado y registrado en la misma transacción
     * @throws ApiException si el permiso ya está abierto
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DepartmentMembership open(UUID actor, User user, Department department, Role role, Instant joinedAt,
            Supplier<ApiException> duplicate) {
        UUID userId = user.getId();
        UUID departmentId = department.getId();
        RoleCode roleCode = role.getCode();
        if (memberships.existsByUserIdAndDepartmentIdAndRoleCodeAndLeftAtIsNull(userId, departmentId, roleCode)) {
            throw duplicate.get();
        }
        DepartmentMembership saved;
        try {
            saved = memberships.saveAndFlush(new DepartmentMembership(user, department, role, joinedAt));
        } catch (DataIntegrityViolationException exception) {
            if (UniqueViolation.matches(exception, "department_memberships_active_unique"))
                throw duplicate.get();
            throw exception;
        }
        recorder.record("DEPARTMENT_MEMBERSHIP_STARTED", "DEPARTMENT_MEMBERSHIP", saved.getId(), actor, null, null,
                joinedAt,
                Map.of("role", roleCode.name(), "userId", userId.toString(), "departmentId", departmentId.toString()));
        return saved;
    }

    private ApiException duplicateMembership() {
        return new ApiException(HttpStatus.CONFLICT, "DEPARTMENT_MEMBERSHIP_DUPLICATE",
                "El usuario ya tiene esa pertenencia activa en el departamento.");
    }
}
