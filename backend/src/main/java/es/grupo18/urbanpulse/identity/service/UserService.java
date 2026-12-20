package es.grupo18.urbanpulse.identity.service;

import java.util.UUID;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.identity.dto.AccountSummaryDTO;
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.dto.DepartmentMembershipDTO;
import es.grupo18.urbanpulse.identity.dto.UpdateMyProfileRequest;
import es.grupo18.urbanpulse.identity.dto.UserDTO;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.repository.DepartmentMembershipRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.security.AccountAccess;

/**
 * Servicio encargado de gestionar las operaciones relacionadas con los usuarios de UrbanPulse. Proporciona
 * funcionalidades para consultar y actualizar el perfil propio, administrar otros usuarios y obtener listados paginados
 * con filtros por roles globales, pertenencias departamentales activas y estado de actividad.
 */
@Service
@RequiredArgsConstructor
public class UserService {

    /**
     * Repositorio utilizado para consultar y modificar los usuarios almacenados en la base de datos.
     */
    private final UserRepository users;
    private final AccountWork work;
    private final AuditRecorder recorder;

    private final DepartmentMembershipRepository memberships;
    private final CursorCodec cursors;

    /**
     * Obtiene los datos del usuario que ha iniciado sesión.
     *
     * @param userId identificador del usuario autenticado
     * @return DTO con los datos del perfil, sus roles globales
     * @throws EntityNotFoundException si el usuario no existe
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserDTO getMe(UUID userId) {
        User user = users.findById(userId).orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado."));

        return UserDTO.from(user);
    }

    /**
     * Actualiza el nombre público del usuario autenticado bajo bloqueo de fila, compartido con contraseña, verificación
     * e Invitaciones.
     *
     * @param version versión emitida en el JWT, comprobada bajo bloqueo
     * @param userId  identificador del usuario cuyo perfil se actualiza
     * @param request datos recibidos para modificar el perfil
     * @return DTO con los datos actualizados, roles globales
     * @throws EntityNotFoundException si el usuario no existe
     * @throws ApiException            si el nombre normalizado incumple sus límites
     */
    @Transactional
    public UserDTO updateMe(UUID userId, long version, UpdateMyProfileRequest request) {
        User user = AccountAccess.account(users, userId, version, true);
        user.updateDisplayName(request.displayName());

        return UserDTO.from(user);
    }

    /**
     * Obtiene los datos de un usuario concreto mediante su identificador. Carga también las asignaciones de roles para
     * construir el DTO.
     *
     * @param userId identificador del usuario que se desea consultar
     * @return DTO con los datos del usuario, sus roles globales
     * @throws EntityNotFoundException si el usuario no existe
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserDTO getUserById(UUID userId) {
        User user = users.findUserWithRolesById(userId)
                .orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado."));

        return UserDTO.from(user);
    }

    /**
     * Actualiza el estado de actividad de un usuario. Esta operación está destinada a la administración de cuentas.
     * Reserva organización en exclusiva y bloquea actor y destino por orden de UUID. Protege al último ADMIN activo y
     * verificado, incluso en autodesactivación. Solo la baja efectiva revoca tokens y retira trabajos sin otro
     * destinatario elegible. Las retiradas, los cambios de estado y la baja comparten instante y transacción. Reactivar
     * la cuenta no restablece los tokens antiguos.
     *
     * @param actor   administrador que solicita el cambio
     * @param token   versión de seguridad de su sesión
     * @param userId  identificador del usuario que se desea modificar
     * @param request datos recibidos para actualizar el estado de la cuenta
     * @return DTO con los datos actualizados, roles globales
     * @throws EntityNotFoundException si el usuario no existe
     * @throws ApiException            si falla la reautorización o la baja dejaría la API sin administradores
     *                                 disponibles
     */
    @Transactional
    public UserDTO updateUser(UUID actor, long token, UUID userId, AdminUpdateUserRequest request) {

        users.lockAccountAdministration();
        users.lockAdministrationPair(actor, userId);
        AccountAccess.administrator(users, actor, token, false);
        User user = users.findForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado."));

        if (user.isActive() && user.isEmailVerified() && !request.active()
                && user.globalRoles().contains(RoleCode.ADMIN) && users.countAvailableAdministrators() <= 1) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ACTIVE_ADMIN",
                    "Debe permanecer al menos un administrador activo con correo verificado.");
        }
        boolean changed = user.isActive() != request.active();
        if (user.isActive() && !request.active())
            user.deactivate(work.withdraw(actor, userId, user.getUpdatedAt()));
        else if (!user.isActive() && request.active())
            user.reactivate();

        if (changed) {
            users.flush();
            recorder.record(request.active() ? "USER_ACTIVATED" : "USER_DEACTIVATED", "USER", userId, actor, null, null,
                    user.getUpdatedAt(), java.util.Map.of());
        }

        return UserDTO.from(user);
    }

    /**
     * Obtiene un listado paginado de usuarios aplicando los filtros indicados. Los resultados se ordenan por fecha de
     * creación descendente y, en caso de empate, por identificador ascendente.
     *
     * @param page     número de página solicitado, comenzando por 1
     * @param pageSize cantidad máxima de usuarios por página
     * @param role     rol global o departamental activo por el que se desea filtrar, o null para no filtrar
     * @param active   estado de actividad por el que se desea filtrar, o null para incluir usuarios activos e inactivos
     * @return DTO con resúmenes y total del mismo filtro en una instantánea
     * @throws ApiException si página, tamaño u offset exceden los límites
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OffsetPage<AccountSummaryDTO> getUsers(int page, int pageSize, RoleCode role, Boolean active) {

        PageMetadata.validate(page, pageSize);
        PageRequest pageable = PageRequest.of(page - 1, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.ASC, "id")));

        Page<User> result = users.searchUsers(role, active, pageable);
        if (!result.isEmpty()) {
            users.findAllWithRolesByIdIn(result.getContent().stream().map(user -> user.getId()).toList());
        }

        return OffsetPage.from(result.map(AccountSummaryDTO::from));
    }

    /**
     * Consulta una página independiente de la activación del departamento o de la cuenta de destino. El titular solo
     * puede acudir a su propia colección. El detalle administrativo admite cuentas dadas de baja.
     *
     * @param actor    cuenta autenticada
     * @param version  versión de seguridad de la sesión
     * @param userId   cuenta gestionada, o null en la ruta personal
     * @param active   vigencia del episodio según la fecha de baja
     * @param cursor   continuación opaca de la misma consulta
     * @param pageSize tamaño solicitado
     * @return episodios ordenados y continuación si existe
     * @throws ApiException            si el actor ya no tiene acceso o el cursor es incompatible
     * @throws EntityNotFoundException si no existe la cuenta gestionada
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPage<DepartmentMembershipDTO> memberships(UUID actor, long version, UUID userId, Boolean active,
            String cursor, int pageSize) {
        if (userId == null) {
            AccountAccess.account(users, actor, version, false);
        } else {
            AccountAccess.administrator(users, actor, version, false);
            if (!users.existsById(userId))
                throw new EntityNotFoundException("Usuario no encontrado.");
        }
        var window = cursors.open(cursor, pageSize, "users/department-memberships/joinedAt:desc,id:asc", actor, userId,
                active);
        var episodes = memberships.history(userId == null ? actor : userId, active, window.at(), window.id(),
                Limit.of(window.limit()));
        return window.page(episodes, membership -> membership.getJoinedAt(), membership -> membership.getId())
                .map(DepartmentMembershipDTO::from);
    }
}
