package es.grupo18.urbanpulse.organization.service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.hibernate.exception.ConstraintViolationException;

import es.grupo18.urbanpulse.identity.model.Role;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.RoleRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.model.DepartmentMembership;
import es.grupo18.urbanpulse.organization.repository.DepartmentMembershipRepository;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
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
     * @param userId       identificador del usuario que se adscribe
     * @param departmentId identificador del departamento de destino
     * @param roleCode     código del rol departamental que se asigna
     * @return pertenencia departamental persistida
     * @throws EntityNotFoundException si no existe el usuario, departamento o rol
     * @throws ApiException            si la cuenta no está activa/verificada, el departamento está inactivo, el rol no
     *                                 es departamental o ya existe la pertenencia activa
     */
    @Transactional
    public DepartmentMembership assign(UUID userId, UUID departmentId, RoleCode roleCode) {
        if (roleCode == null || !roleCode.isDepartmental()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "DEPARTMENT_ROLE_REQUIRED",
                    "La pertenencia debe utilizar un rol de ámbito departamental.");
        }

        users.lockAccountAdministration();
        User user = users.findForEmailVerification(userId)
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

        if (memberships.existsByUserIdAndDepartmentIdAndRoleCodeAndLeftAtIsNull(userId, departmentId, roleCode)) {
            throw duplicateMembership();
        }

        Instant observed = clock.instant();
        Instant joinedAt = memberships.lastEnd(userId, departmentId, roleCode)
                .map(previous -> BusinessTime.after(observed, previous)).orElseGet(() -> BusinessTime.after(observed));
        DepartmentMembership membership = new DepartmentMembership(user, department, role, joinedAt);

        try {
            var saved = memberships.saveAndFlush(membership);
            recorder.record("DEPARTMENT_MEMBERSHIP_STARTED", "DEPARTMENT_MEMBERSHIP", saved.getId(),
                    recorder.currentActor(), null, null, joinedAt, java.util.Map.of("role", roleCode.name(),
                            "userId", userId.toString(), "departmentId", departmentId.toString()));
            return saved;
        } catch (DataIntegrityViolationException exception) {
            if (isActiveMembershipDuplicate(exception)) {
                throw duplicateMembership();
            }
            throw exception;
        }
    }

    /**
     * Crea una excepción uniforme para los intentos de duplicar una pertenencia activa.
     *
     * @return excepción de conflicto de pertenencia departamental
     */
    private ApiException duplicateMembership() {
        return new ApiException(HttpStatus.CONFLICT, "DEPARTMENT_MEMBERSHIP_DUPLICATE",
                "El usuario ya tiene esa pertenencia activa en el departamento.");
    }

    /**
     * Identifica la violación del índice único parcial que protege las pertenencias activas frente a operaciones
     * concurrentes.
     *
     * @param exception excepción de integridad devuelta por Spring
     * @return true si la restricción vulnerada es la de pertenencias activas
     */
    private boolean isActiveMembershipDuplicate(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && "23505".equals(violation.getSQLState())
                    && "department_memberships_active_unique".equals(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}
