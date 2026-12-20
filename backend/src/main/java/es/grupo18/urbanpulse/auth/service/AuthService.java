package es.grupo18.urbanpulse.auth.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import es.grupo18.urbanpulse.auth.dto.ChangePasswordRequest;
import es.grupo18.urbanpulse.auth.dto.LoginRequest;
import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.identity.model.Role;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.model.UserRole;
import es.grupo18.urbanpulse.identity.repository.RoleRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.identity.repository.UserRoleRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;

/**
 * Servicio encargado de gestionar la autenticación de usuarios. Implementa el registro, inicio de sesión y cambio de
 * contraseña, incluyendo el cifrado de credenciales, asignación de roles e invalidación de JWT. Integra la creación
 * transaccional de solicitudes de verificación del correo electrónico durante el registro.
 */
@Service
public class AuthService {

    private final UserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final Clock clock;
    private final PasswordEncoder passwords;
    private final JwtTokenService tokens;
    private final TransactionTemplate transactions;
    private final EmailVerificationService verification;
    private final String dummyHash;

    /**
     * Inicializa el servicio de autenticación con los repositorios, componentes de seguridad y servicios necesarios
     * para gestionar usuarios y credenciales. Configura las transacciones de registro y genera un hash ficticio para
     * reducir diferencias temporales durante el inicio de sesión.
     *
     * @param users                 repositorio de usuarios
     * @param roles                 repositorio del catálogo de roles
     * @param userRoles             repositorio de asignaciones de roles globales
     * @param clock                 reloj de negocio para el alta y la verificación
     * @param passwords             codificador y verificador de contraseñas BCrypt
     * @param tokens                servicio de generación de tokens JWT
     * @param manager               gestor de transacciones de la aplicación
     * @param verification          servicio de verificación del correo electrónico
     */
    public AuthService(UserRepository users, RoleRepository roles, UserRoleRepository userRoles,
            Clock clock, PasswordEncoder passwords, JwtTokenService tokens,
            PlatformTransactionManager manager, EmailVerificationService verification) {

        this.users = users;
        this.roles = roles;
        this.userRoles = userRoles;
        this.clock = clock;
        this.passwords = passwords;
        this.tokens = tokens;
        this.transactions = new TransactionTemplate(manager);
        this.verification = verification;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    /**
     * Registra un nuevo usuario y le asigna el rol global CITIZEN dentro de una transacción, devolviendo un JWT de
     * acceso. Guarda también la solicitud de verificación y publica su envío para después del commit.
     *
     * @param request datos de registro del nuevo usuario
     * @return respuesta con el token JWT y los datos públicos del usuario
     * @throws ApiException si el correo ya está registrado o la contraseña supera el límite permitido
     */
    public TokenDTO register(RegisterRequest request) {
        checkBcryptLength(request.password());
        String hash = passwords.encode(request.password());

        try {
            User user = transactions.execute(status -> {
                User created = users.saveAndFlush(new User(request.displayName(), request.email(), hash, clock.instant()));
                Role citizen = roles.findById(RoleCode.CITIZEN).orElseThrow();
                userRoles.saveAndFlush(new UserRole(created, citizen));
                verification.createForRegistration(created);
                return created;
            });

            return tokens.issue(user, Set.of(RoleCode.CITIZEN));
        }

        catch (DataIntegrityViolationException ex) {
            if (UniqueViolation.matches(ex, "users_email_unique")) {
                throw new ApiException(HttpStatus.CONFLICT, "EMAIL_CONFLICT", "El correo ya está registrado.");
            }
            throw ex;
        }
    }

    /**
     * Compara la contraseña fuera de la transacción. Después obtiene en una sola lectura la identidad,
     * la credencial y los roles actuales para no emitir una sesión con información sustituida.
     *
     * @param request credenciales de inicio de sesión
     * @return token e identidad de sesión, limitada si el correo está pendiente de verificación
     * @throws ApiException ante credenciales inválidas, baja, cambio concurrente o falta del rol base
     */
    public TokenDTO login(LoginRequest request) {
        String email = request.email();
        var credential = users.findCredentialByEmail(email).orElse(null);
        boolean valid = matches(request.password(), credential == null ? dummyHash : credential.passwordHash());
        if (!valid || credential == null) {
            throw ApiException.unauthorized();
        }

        User user = users.findByEmail(email).orElseThrow(ApiException::unauthorized);
        var currentRoles = user.globalRoles();
        if (!user.isActive() || !credential.id().equals(user.getId())
                || credential.tokenVersion() != user.getTokenVersion()
                || !credential.passwordHash().equals(user.getPasswordHash())
                || !currentRoles.contains(RoleCode.CITIZEN)) {
            throw ApiException.unauthorized();
        }
        return tokens.issue(user, currentRoles);
    }

    /**
     * Cambia la contraseña de un usuario tras verificar su contraseña actual y la versión del JWT, utilizando un
     * bloqueo pesimista para evitar conflictos concurrentes e invalidando los tokens anteriores.
     *
     * @param id               identificador del usuario
     * @param presentedVersion versión del JWT utilizado en la petición
     * @param request          datos necesarios para cambiar la contraseña
     * @throws ApiException si la autenticación no es válida o la nueva contraseña supera el límite permitido
     */
    @Transactional
    public void changePassword(UUID id, long presentedVersion, ChangePasswordRequest request) {
        User user = users.findForUpdate(id).orElseThrow(ApiException::unauthorized);
        if (!user.isActive() || user.getTokenVersion() != presentedVersion) {
            throw ApiException.unauthorized();
        }

        if (!matches(request.currentPassword(), user.getPasswordHash())) {
            throw ApiException.unauthorized();
        }

        checkBcryptLength(request.newPassword());
        user.changePassword(passwords.encode(request.newPassword()));
        users.flush();
    }

    /**
     * Comprueba si una contraseña coincide con su hash BCrypt. Rechaza contraseñas que superan los 72 bytes, ejecutando
     * igualmente una comparación ficticia para reducir diferencias temporales.
     *
     * @param raw  contraseña en texto plano
     * @param hash hash BCrypt contra el que se realiza la comprobación
     * @return true si la contraseña coincide y tiene una longitud válida
     */
    private boolean matches(String raw, String hash) {
        if (raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            passwords.matches("invalid-overlong-password", dummyHash);
            return false;
        }

        return passwords.matches(raw, hash);
    }

    /**
     * Comprueba que una contraseña no supere los 72 bytes en UTF-8, límite de longitud admitido por la implementación
     * de BCrypt.
     *
     * @param raw contraseña en texto plano que se desea validar
     * @throws ApiException si la contraseña supera los 72 bytes
     */
    private static void checkBcryptLength(String raw) {
        if (raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "PASSWORD_LENGTH",
                    "La contraseña no puede superar 72 bytes UTF-8.");
        }
    }
}
