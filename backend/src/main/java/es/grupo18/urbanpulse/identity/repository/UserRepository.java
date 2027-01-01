package es.grupo18.urbanpulse.identity.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;

/**
 * Repositorio JPA encargado del acceso y persistencia de usuarios. Proporciona consultas para autenticación, obtención
 * del estado de seguridad, gestión de roles y actualización segura de contraseñas y verificación del correo
 * electrónico.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Comprueba si la coordinación o una adscripción técnica vigente habilitan el panel.
     *
     * @param actor cuenta vigente
     * @return si participa en una unidad activa, aunque aún no tenga trabajo asignado
     */
    @Query(value = """
            select exists(select from department_memberships m join departments d on d.id=m.department_id
              where m.user_id=:actor and m.left_at is null and d.active
                and m.role_code in ('DEPARTMENT_COORDINATOR','TECHNICIAN'))
            """, nativeQuery = true)
    boolean hasOperationalMembership(UUID actor);

    /**
     * Proyección mínima para comparar la contraseña fuera de la transacción.
     *
     * @param id           identidad vigente al iniciar la comparación
     * @param passwordHash hash que se contrasta fuera de la transacción
     * @param tokenVersion versión que debe seguir vigente al emitir
     */
    record Credential(UUID id, String passwordHash, long tokenVersion) {
        @Override
        public String toString() {
            return "Credential[REDACTED]";
        }
    }

    /**
     * Busca la credencial sin cargar pertenencias. La emisión exige una segunda comprobación.
     *
     * @param email dirección normalizada
     * @return datos mínimos para comparar la contraseña sin mantener la conexión durante BCrypt
     */
    Optional<Credential> findCredentialByEmail(String email);

    /**
     * Busca un usuario por su correo electrónico, cargando también sus asignaciones de roles globales.
     *
     * @param email correo electrónico normalizado del usuario
     * @return usuario encontrado, o un Optional vacío si no existe
     */
    @EntityGraph(attributePaths = "userRoles")
    Optional<User> findByEmail(String email);

    /**
     * Busca un usuario aplicando un bloqueo pesimista de escritura sin cargar colecciones. Los permisos se consultan
     * después de adquirir la fila y se mantienen protegidos hasta finalizar la transacción.
     *
     * @param id identificador del usuario
     * @return usuario bloqueado, o un Optional vacío si no existe
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findForUpdate(@Param("id") UUID id);

    /**
     * Consulta el estado de seguridad de un usuario y sus roles globales actuales. Devuelve una fila por asignación de
     * rol, incluso si no tiene ninguna, para comprobar la validez de sus JWT.
     *
     * @param id identificador del usuario
     * @return filas con actividad, verificación del correo, versión del token y roles
     */
    @Query("""
            select u.active as active, u.emailVerified as emailVerified,
                   u.tokenVersion as tokenVersion, r.id.roleCode as roleCode
            from User u
            left join u.userRoles r
            where u.id = :id
            """)
    List<SecurityState> findSecurityState(@Param("id") UUID id);

    /**
     * Proyección de los datos de seguridad necesarios para autenticar un usuario, incluyendo actividad, verificación
     * del correo, versión del token y rol global. El código del rol puede ser null si no existen asignaciones.
     */
    interface SecurityState {

        /**
         * Obtiene el estado de actividad de la cuenta.
         *
         * @return true si la cuenta está activa; false en caso contrario
         */
        boolean getActive();

        /**
         * Obtiene el estado actual de verificación del correo electrónico.
         *
         * @return true si el correo está verificado; false en caso contrario
         */
        boolean getEmailVerified();

        /**
         * Obtiene la versión actual de los tokens del usuario.
         *
         * @return versión del token almacenada en la base de datos
         */
        long getTokenVersion();

        /**
         * Obtiene el código del rol asociado a la fila de seguridad.
         *
         * @return código del rol global, o null si no existe una asignación
         */
        RoleCode getRoleCode();
    }

    /**
     * Busca un usuario por su identificador y carga sus asignaciones de roles. Evita consultas adicionales al acceder
     * posteriormente a los roles.
     *
     * @param id identificador del usuario
     * @return usuario encontrado con sus roles, o un Optional vacío si no existe
     */
    @EntityGraph(attributePaths = "userRoles")
    @Query("select u from User u where u.id = :id")
    Optional<User> findUserWithRolesById(@Param("id") UUID id);

    /**
     * Busca usuarios aplicando filtros opcionales por rol global o por rol departamental activo y estado de actividad.
     * Los resultados se devuelven de forma paginada y ordenada según el objeto Pageable recibido.
     *
     * @param role     rol global o departamental activo que deben tener los usuarios, o null para no filtrar
     * @param active   estado de actividad requerido, o null para no filtrar
     * @param pageable configuración de paginación y ordenación
     * @return página con los usuarios que cumplen los filtros
     */
    @Query("""
            select u
            from User u
            where (:active is null or u.active = :active)
              and (
                  :role is null
                  or exists (
                      select ur
                      from UserRole ur
                      where ur.user = u
                        and ur.id.roleCode = :role
                  )
                  or exists (
                      select membership
                      from DepartmentMembership membership
                      where membership.user = u
                        and membership.role.code = :role
                        and membership.leftAt is null
                  )
              )
            """)
    Page<User> searchUsers(@Param("role") RoleCode role, @Param("active") Boolean active, Pageable pageable);

    /**
     * Carga los roles de los usuarios ya seleccionados por la página SQL. No pagina un fetch de colección: mantiene el
     * límite y los totales originales.
     *
     * @param ids identificadores de una página no vacía
     * @return usuarios con sus roles inicializados en el contexto de persistencia
     */
    @EntityGraph(attributePaths = "userRoles")
    @Query("select u from User u where u.id in :ids")
    List<User> findAllWithRolesByIdIn(@Param("ids") List<UUID> ids);

    /**
     * Reserva en modo exclusivo la misma clave que las decisiones de trabajo toman en modo compartido. Se adquiere
     * antes de bloquear cuentas y PostgreSQL la libera tanto al confirmar como al abortar.
     *
     * @return true al adquirir la reserva exclusiva de esta transacción
     */
    @Query(value = "select true from pg_advisory_xact_lock(182011, 1)", nativeQuery = true)
    boolean lockAccountAdministration();

    /**
     * Claves de actor y destinatario bloqueadas en orden de base de datos.
     *
     * @param actor  cuenta autenticada
     * @param target cuenta administrada
     * @return claves de actor y destinatario bloqueadas en orden de base de datos
     */
    @Query(value = "select id from users where id in (:actor,:target) order by id for update", nativeQuery = true)
    List<UUID> lockAdministrationPair(UUID actor, UUID target);

    /**
     * Cuenta administradores globales que todavía pueden acceder a la API. Se consulta bajo el bloqueo de
     * administración para evitar bajas simultáneas.
     *
     * @return cuentas activas, verificadas y con asignación global ADMIN
     */
    @Query("select count(u) from User u where u.active = true and u.emailVerified = true "
            + "and exists (select r from UserRole r where r.user = u and r.id.roleCode = es.grupo18.urbanpulse.identity.model.RoleCode.ADMIN)")
    long countAvailableAdministrators();
}
