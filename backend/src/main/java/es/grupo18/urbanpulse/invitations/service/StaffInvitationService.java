package es.grupo18.urbanpulse.invitations.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;

import lombok.RequiredArgsConstructor;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.identity.model.Role;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.model.UserRole;
import es.grupo18.urbanpulse.identity.model.UserRoleId;
import es.grupo18.urbanpulse.identity.repository.RoleRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.identity.repository.UserRoleRepository;
import es.grupo18.urbanpulse.invitations.config.StaffInvitationProperties;
import es.grupo18.urbanpulse.invitations.dto.InvitationDTO;
import es.grupo18.urbanpulse.invitations.dto.InvitationQuery;
import es.grupo18.urbanpulse.invitations.dto.InvitationRedemptionDTO;
import es.grupo18.urbanpulse.invitations.dto.InvitationRequest;
import es.grupo18.urbanpulse.invitations.mail.StaffInvitationRequested;
import es.grupo18.urbanpulse.invitations.model.StaffInvitation;
import es.grupo18.urbanpulse.invitations.repository.StaffInvitationRepository;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.organization.service.DepartmentMembershipService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.security.AccountAccess;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * La emisión bloquea al administrador y, cuando procede, al departamento. La revocación bloquea al administrador y
 * después la invitación. El canje reserva primero la organización en modo exclusivo y luego bloquea cuenta, invitación
 * y departamento opcional. Así también se serializan dos códigos diferentes que conceden el mismo permiso. Cada
 * escritura y sus hechos comparten transacción.
 */
@Service
@RequiredArgsConstructor
public class StaffInvitationService {

    private final StaffInvitationRepository invitations;
    private final UserRepository users;
    private final UserRoleRepository userRoles;
    private final RoleRepository roles;
    private final DepartmentRepository departments;
    private final DepartmentMembershipService memberships;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;
    private final InvitationCodeService codes;
    private final StaffInvitationProperties properties;
    private final ApplicationEventPublisher events;
    private final Validator validator;
    private final EntityManager entityManager;
    private final Clock clock;

    /**
     * Emite una invitación y su auditoría, sin crear ni buscar la cuenta destinataria.
     *
     * @param actor   identificador ADMIN del JWT
     * @param version versión JWT que se revalida bajo bloqueo
     * @param request variante de creación estricta
     * @return metadatos; nunca código ni digest
     * @throws ApiException por autenticación, permisos o datos inválidos
     */
    @Transactional
    public InvitationDTO create(UUID actor, long version, InvitationRequest request) {
        User admin = AccountAccess.administrator(users, actor, version, true);
        if (invalid(request))
            throw invalidInput();

        if (request.role() == RoleCode.CITIZEN || request.role().isDepartmental() != (request.departmentId() != null)) {
            throw invalidInput();
        }

        Department department = request.departmentId() == null ? null : activeDepartment(request.departmentId());
        Role role = roles.findById(request.role()).orElseThrow(StaffInvitationService::invalidInput);
        Instant now = BusinessTime.after(clock.instant());

        String code = codes.generate();

        StaffInvitation invitation = invitations.saveAndFlush(new StaffInvitation(codes.hash(code), request.email(),
                role, department, admin, now, now.plus(Duration.ofDays(properties.ttlDays()))));

        recordEvent(admin, "STAFF_INVITATION_CREATED", invitation, now);

        events.publishEvent(new StaffInvitationRequested(invitation.getEmail(), code, role.getCode(),
                department == null ? null : department.getName(), invitation.getExpiresAt()));

        return InvitationDTO.from(invitation, now);
    }

    /**
     * Consulta un recurso administrativo.
     *
     * @param actor   ADMIN solicitante
     * @param version versión JWT
     * @param id      invitación
     * @return metadatos con estado derivado
     * @throws ApiException si falta autorización o el recurso no existe
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InvitationDTO get(UUID actor, long version, UUID id) {
        AccountAccess.administrator(users, actor, version, false);
        return InvitationDTO.from(invitations.findById(id).orElseThrow(StaffInvitationService::notFound),
                BusinessTime.after(clock.instant()));
    }

    /**
     * Filtra en SQL antes de paginar; usa un solo instante para estado y proyección.
     *
     * @param actor   ADMIN solicitante
     * @param version versión JWT
     * @param query   filtros exactos y página basada en 1
     * @return página vacía con totales reales si el offset supera los resultados
     * @throws ApiException si faltan permisos o los filtros no son admisibles
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OffsetPage<InvitationDTO> list(UUID actor, long version, InvitationQuery query) {
        AccountAccess.administrator(users, actor, version, false);
        if (invalid(query) || query.email() != null && query.email().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetros de consulta no válidos.");
        }
        PageMetadata.validate(query.page(), query.pageSize());

        Instant now = BusinessTime.after(clock.instant());

        var page = invitations.findAll(filters(query, now),
                PageRequest.of(query.page() - 1, query.pageSize(), Sort.by(Sort.Direction.DESC, "createdAt", "id")));

        return OffsetPage.from(page.map(i -> InvitationDTO.from(i, now)));
    }

    /**
     * Revoca una invitación desde su emisión y antes de caducar, conservando actor e historia.
     *
     * @param actor   ADMIN responsable
     * @param version versión JWT
     * @param id      invitación
     * @throws ApiException por falta de permisos, ausencia o estado final (409)
     */
    @Transactional
    public void revoke(UUID actor, long version, UUID id) {
        User admin = AccountAccess.administrator(users, actor, version, true);
        StaffInvitation invitation = invitations.findLockedById(id).orElseThrow(StaffInvitationService::notFound);
        Instant now = BusinessTime.after(clock.instant());

        if (!invitation.usableAt(now)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVITATION_NOT_ACTIVE", "La invitación no está activa.");
        }

        invitation.revoke(admin, now);
        recordEvent(admin, "STAFF_INVITATION_REVOKED", invitation, now);
        invitations.flush();
    }

    /**
     * Canjea una invitación activa de un solo uso para el titular autenticado. Comprueba la identidad, el destinatario,
     * el estado de la invitación y la ausencia de un permiso equivalente antes de concederlo y auditarlo. Comprueba la
     * vigencia tras las esperas y para el instante efectivo del episodio, que debe ser anterior a la caducidad. Un
     * fallo revierte también la concesión del permiso.
     *
     * @param actor   identificador del usuario autenticado
     * @param version versión del JWT presentada por el usuario
     * @param code    código de invitación recibido en el cuerpo de la petición
     * @return datos del permiso concedido y el instante del canje
     * @throws ApiException si la cuenta o su versión no son válidas (401), falta verificar el correo (403), la
     *                      invitación o el departamento no son válidos (422), o el usuario ya posee el permiso (409)
     */
    @Transactional
    public InvitationRedemptionDTO redeem(UUID actor, long version, String code) {
        if (!codes.validFormat(code)) {
            throw invalidCode();
        }

        users.lockAccountAdministration();
        User user = AccountAccess.account(users, actor, version, true);

        StaffInvitation invitation = invitations.findLockedByCodeHash(codes.hash(code))
                .orElseThrow(StaffInvitationService::invalidCode);

        if (!invitation.usableAt(BusinessTime.after(clock.instant()))
                || !user.getEmail().equals(invitation.getEmail())) {
            throw invalidCode();
        }

        Role role = invitation.getRole();

        Department department = invitation.getDepartment() == null ? null
                : activeDepartment(invitation.getDepartment().getId());

        Instant observed = BusinessTime.after(clock.instant());
        if (!invitation.usableAt(observed))
            throw invalidCode();
        Instant now = observed;
        if (department == null) {
            grantGlobal(user, role, now);
        } else {
            now = memberships.openingTime(user, department, role.getCode(), observed);
            if (!invitation.usableAt(now))
                throw invalidCode();
            memberships.open(actor, user, department, role, now, StaffInvitationService::duplicatePermission);
        }
        invitation.redeem(user, now);
        recordEvent(user, "STAFF_INVITATION_REDEEMED", invitation, now);
        invitations.flush();

        return new InvitationRedemptionDTO(invitation.getId(), role.getCode(),
                role.getCode().isGlobal() ? "GLOBAL" : "DEPARTMENT", department == null ? null : department.getId(),
                now);
    }

    /**
     * Recupera y bloquea un departamento que debe existir y estar activo para emitir o canjear una invitación
     * departamental.
     *
     * @param id identificador del departamento
     * @return departamento activo recuperado bajo bloqueo
     * @throws ApiException si el departamento no existe o está inactivo (422)
     */
    private Department activeDepartment(UUID id) {
        return departments.findForUpdate(id).filter(department -> department.isActive())
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_DEPARTMENT",
                        "El departamento no está disponible."));
    }

    /** Fuerza INSERT para que merge no absorba una colisión de la clave compuesta. */
    private void grantGlobal(User user, Role role, Instant now) {
        if (userRoles.existsById(new UserRoleId(user.getId(), role.getCode())))
            throw duplicatePermission();
        try {
            entityManager.persist(new UserRole(user, role));
            entityManager.flush();
        } catch (jakarta.persistence.PersistenceException ex) {
            if (UniqueViolation.matches(ex, "user_roles_pkey"))
                throw duplicatePermission();
            throw ex;
        }
        recorder.record("USER_ROLE_GRANTED", "USER", user.getId(), user.getId(), null, null, now,
                Map.of("role", role.getCode().name()));
    }

    /**
     * Registra un evento de auditoría de invitaciones sin incluir el código original ni su HMAC. Conserva el rol y,
     * cuando procede, el departamento.
     *
     * @param actor      usuario que realiza la operación
     * @param action     código de la acción auditada
     * @param invitation invitación sobre la que se ha actuado
     * @param now        instante de la operación
     */
    private void recordEvent(User actor, String action, StaffInvitation invitation, Instant now) {
        Map<String, String> details = new HashMap<>();
        RoleCode role = invitation.getRole().getCode();
        details.put("role", role.name());
        details.put("scope", role.isGlobal() ? "GLOBAL" : "DEPARTMENT");

        if (invitation.getDepartment() != null) {
            details.put("departmentId", invitation.getDepartment().getId().toString());
        }

        recorder.record(action, "StaffInvitation", invitation.getId(), actor.getId(), null, null, now, details);
    }

    /**
     * Construye los predicados SQL para filtrar las invitaciones antes de paginarlas. Calcula ACTIVE y EXPIRED respecto
     * a un mismo instante; la igualdad con expiresAt corresponde a EXPIRED.
     *
     * @param filter filtros opcionales de estado, destinatario, rol y departamento
     * @param now    instante usado para determinar los estados temporales
     * @return especificación JPA aplicable a la consulta paginada
     */
    private Specification<StaffInvitation> filters(InvitationQuery filter, Instant now) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (filter.email() != null) {
                predicates.add(cb.equal(root.get("email"), filter.email()));
            }

            if (filter.role() != null) {
                predicates.add(cb.equal(root.get("role").get("code"), filter.role()));
            }

            if (filter.departmentId() != null) {
                predicates.add(cb.equal(root.get("department").get("id"), filter.departmentId()));
            }

            if (filter.status() != null) {
                Predicate pending = cb.and(cb.isNull(root.get("redeemedAt")), cb.isNull(root.get("revokedAt")));
                predicates.add(switch (filter.status()) {
                case ACTIVE -> cb.and(pending, cb.greaterThan(root.get("expiresAt"), now));
                case EXPIRED -> cb.and(pending, cb.lessThanOrEqualTo(root.get("expiresAt"), now));
                case REDEEMED -> cb.isNotNull(root.get("redeemedAt"));
                case REVOKED -> cb.isNotNull(root.get("revokedAt"));
                });
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private boolean invalid(Object value) {
        return value == null || !validator.validate(value).isEmpty();
    }

    /**
     * Construye el error uniforme para datos de entrada no válidos.
     *
     * @return excepción HTTP 422 con código VALIDATION_ERROR
     */
    private static ApiException invalidInput() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "Los datos no son válidos.");
    }

    /**
     * Construye un error no enumerable para un código de invitación no válido, caducado, revocado, utilizado o
     * perteneciente a otra identidad.
     *
     * @return excepción HTTP 422 con código INVALID_INVITATION_CODE
     */
    private static ApiException invalidCode() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_INVITATION_CODE",
                "El código de invitación no es válido.");
    }

    /**
     * Construye el error para un permiso que el usuario ya posee.
     *
     * @return excepción HTTP 409 con código PERMISSION_ALREADY_GRANTED
     */
    private static ApiException duplicatePermission() {
        return new ApiException(HttpStatus.CONFLICT, "PERMISSION_ALREADY_GRANTED", "El permiso ya está concedido.");
    }

    /**
     * Construye el error para una invitación administrativa inexistente.
     *
     * @return excepción HTTP 404 con código INVITATION_NOT_FOUND
     */
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "Invitación no encontrada.");
    }
}
