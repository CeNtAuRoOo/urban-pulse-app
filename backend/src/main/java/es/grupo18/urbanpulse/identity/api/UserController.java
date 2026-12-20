package es.grupo18.urbanpulse.identity.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.identity.dto.AccountSummaryDTO;
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.dto.DepartmentMembershipDTO;
import es.grupo18.urbanpulse.identity.dto.UpdateMyProfileRequest;
import es.grupo18.urbanpulse.identity.dto.UserDTO;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.service.UserService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

import lombok.RequiredArgsConstructor;

/**
 * Controlador REST encargado de gestionar los endpoints relacionados con los usuarios de UrbanPulse. Permite consultar
 * y modificar el perfil propio, así como realizar operaciones administrativas sobre otros usuarios.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/users")
public class UserController {

    /**
     * Servicio que contiene la lógica de negocio relacionada con la gestión de usuarios.
     */
    private final UserService userService;

    /**
     * Obtiene el perfil del usuario autenticado. El identificador se extrae del JWT recibido en la petición.
     *
     * @param jwt token JWT del usuario autenticado
     * @return DTO con los datos del perfil y sus roles
     */
    @GetMapping(value = "/me", produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
    public UserDTO getMe(@AuthenticationPrincipal Jwt jwt) {
        UUID userId = DatabaseJwtAuthenticationConverter.subject(jwt);

        return userService.getMe(userId);
    }

    /**
     * Actualiza el perfil del usuario autenticado. Valida los datos recibidos antes de enviarlos al servicio.
     *
     * @param jwt     token JWT del usuario autenticado
     * @param request datos necesarios para actualizar el perfil
     * @return DTO con los datos actualizados del usuario
     */
    @PatchMapping(value = "/me", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
    @ResponseStatus(HttpStatus.OK)
    public UserDTO updateMe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateMyProfileRequest request) {

        UUID userId = DatabaseJwtAuthenticationConverter.subject(jwt);

        return userService.updateMe(userId, DatabaseJwtAuthenticationConverter.version(jwt), request);
    }

    /**
     * Obtiene los datos de un usuario concreto. Este endpoint requiere que el usuario autenticado tenga el rol ADMIN.
     *
     * @param userId identificador del usuario que se desea consultar
     * @return DTO con los datos del usuario y sus roles
     */
    @GetMapping(value = "/{userId}", produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('EMAIL_VERIFIED')")
    public UserDTO getUserById(@PathVariable UUID userId) {
        return userService.getUserById(userId);
    }

    /**
     * Actualiza el estado de actividad de un usuario. Esta operación está restringida a usuarios con el rol ADMIN.
     *
     * @param jwt     credencial del administrador
     * @param userId  identificador del usuario que se desea modificar
     * @param request datos necesarios para actualizar su estado
     * @return DTO con los datos actualizados del usuario
     */
    @PatchMapping(value = "/{userId}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('EMAIL_VERIFIED')")
    public UserDTO updateUser(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @Valid @RequestBody AdminUpdateUserRequest request) {

        return userService.updateUser(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), userId, request);
    }

    /**
     * Obtiene un listado paginado de usuarios. Permite aplicar filtros opcionales por rol global, rol departamental
     * activo y estado de actividad. Este endpoint requiere permisos de administrador.
     *
     * @param page     número de página solicitado, comenzando por 1
     * @param pageSize cantidad de usuarios por página
     * @param role     rol global o departamental utilizado como filtro, si se especifica
     * @param active   estado de actividad utilizado como filtro, si se especifica
     * @return DTO con los usuarios, sus roles globales y datos de paginación
     * @throws ApiException si los parámetros de paginación no son válidos
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('EMAIL_VERIFIED')")
    public OffsetPage<AccountSummaryDTO> getUsers(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) RoleCode role,
            @RequestParam(required = false) Boolean active) {

        return userService.getUsers(page, pageSize, role, active);
    }

    /**
     * Consulta los episodios departamentales de la cuenta autenticada.
     *
     * @param jwt credencial del titular
     * @param active vigentes, finalizados o todos si se omite
     * @param cursor continuación opaca de la colección personal
     * @param pageSize máximo de episodios que se entregan
     * @return episodios del titular, con su identificador de gestión
     */
    @GetMapping(value = "/me/department-memberships", produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
    public CursorPage<DepartmentMembershipDTO> myMemberships(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Boolean active, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return userService.memberships(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), null, active, cursor, pageSize);
    }

    /**
     * Consulta el historial departamental de una cuenta bajo autorización administrativa.
     *
     * @param jwt credencial de administración
     * @param userId cuenta consultada
     * @param active vigentes, finalizados o todos si se omite
     * @param cursor continuación opaca para la misma cuenta y filtro
     * @param pageSize máximo de episodios que se entregan
     * @return episodios del usuario, aunque la cuenta esté inactiva
     */
    @GetMapping(value = "/{userId}/department-memberships", produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('EMAIL_VERIFIED')")
    public CursorPage<DepartmentMembershipDTO> memberships(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RequestParam(required = false) Boolean active, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return userService.memberships(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), userId, active, cursor, pageSize);
    }
}
