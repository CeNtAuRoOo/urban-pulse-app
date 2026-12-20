package es.grupo18.urbanpulse.incidents.service;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.AccountAccess;

/**
 * Revalida la cuenta en la base de datos y autoriza el acceso al expediente operativo dentro de una transacción durante
 * el uso de las entidades.
 */
@Component
@RequiredArgsConstructor
public class IncidentAccess {

    private final UserRepository users;
    private final IncidentRepository incidents;

    /**
     * Revalida la cuenta y, en escrituras, coordina su bloqueo con identidad.
     *
     * @param id           sujeto autenticado
     * @param tokenVersion versión vigente del JWT
     * @param writing      si se debe bloquear el usuario
     * @return usuario activo, verificado y con roles cargados
     * @throws ApiException 401 por cuenta/token inválido; 403 sin verificar
     */
    public User account(UUID id, long tokenVersion, boolean writing) {
        return AccountAccess.account(users, id, tokenVersion, writing);
    }

    /**
     * Expediente visible también por ejecución vigente, sin ampliar la supervisión.
     *
     * @param actor cuenta autenticada
     * @param id    identificador solicitado
     * @param lock  solicita bloqueo de escritura
     * @return expediente visible también por ejecución vigente, sin ampliar la supervisión
     */
    public Incident visible(User actor, UUID id, boolean lock) {
        return authorized(actor, id, lock, true);
    }

    /** Carga el agregado una vez y distingue supervisión de lectura por asignación. */
    private Incident authorized(User actor, UUID id, boolean lock, boolean includeWork) {
        if (lock)
            incidents.lockParentKey(id).orElseThrow(IncidentAccess::missing);
        var incident = incidents.findById(id).orElseThrow(IncidentAccess::missing);
        if (incident.getMergedInto() == null && (isStaff(actor) || coordinates(actor, incident)
                || (includeWork && incidents.executes(actor.getId(), id))))
            return incident;
        throw missing();
    }

    /**
     * Impide modificar el enrutamiento incluso en una vuelta a cola.
     *
     * @param id identificador solicitado
     */
    public void requireUndistributed(UUID id) {
        if (incidents.distributed(id))
            throw new ApiException(HttpStatus.CONFLICT, "WORK_ALREADY_DISTRIBUTED",
                    "El expediente ya tiene historial de trabajo.");
    }

    /**
     * Recupera el expediente dentro del ámbito global o de la coordinación vigente.
     *
     * @param actor cuenta revalidada
     * @param id    expediente
     * @param lock  escritura dentro de la transacción
     * @return expediente autorizado
     */
    public Incident operational(User actor, UUID id, boolean lock) {
        return authorized(actor, id, lock, false);
    }

    /**
     * Comprueba la pertenencia frente al departamento que actualmente responde del expediente.
     *
     * @param actor    cuenta revalidada
     * @param incident expediente consultado
     * @return true para la coordinación vigente del departamento responsable
     */
    public boolean coordinates(User actor, Incident incident) {
        return incident.getAssignedDepartment() != null
                && incidents.coordinates(actor.getId(), incident.getAssignedDepartment().getId());
    }

    /**
     * Oculta la existencia de expedientes absorbidos o ajenos al ámbito de lectura.
     *
     * @return error 404 común para recursos ausentes y no visibles
     */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "INCIDENT_NOT_FOUND", "Incidencia no encontrada.");
    }

    /**
     * Determina si la cuenta dispone de acceso global al módulo.
     *
     * @param user cuenta vigente
     * @return acceso transversal solo por rol global
     */
    public static boolean isStaff(User user) {
        var roles = user.globalRoles();
        return roles.contains(RoleCode.ADMIN) || roles.contains(RoleCode.OPERATOR);
    }

    /**
     * Restringe una acción de tramitación interna a administración y operación global.
     *
     * @param user cuenta vigente ya autenticada
     * @throws ApiException con 403 si la titularidad o el ámbito municipal no bastan para la operación
     */
    public static void requireStaff(User user) {
        if (!isStaff(user))
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.");
    }
}
