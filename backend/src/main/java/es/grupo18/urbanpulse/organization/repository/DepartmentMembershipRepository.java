package es.grupo18.urbanpulse.organization.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.organization.model.DepartmentMembership;

/** Consultas de episodios y vigencia en la organización municipal. */
public interface DepartmentMembershipRepository extends JpaRepository<DepartmentMembership, UUID> {

    /**
     * Lee el historial con departamento y rol en la misma sentencia. La segunda clave se ordena al revés de la primera.
     *
     * @param userId titular del historial
     * @param active true para vigentes, false para finalizados, null para todos
     * @param at     última alta entregada, con precisión de base de datos
     * @param id     último episodio entregado en ese instante
     * @param limit  tamaño solicitado más uno
     * @return tramo en orden de alta descendente y UUID ascendente
     */
    @EntityGraph(attributePaths = { "department", "role" })
    @Query("""
            select m from DepartmentMembership m
            where m.user.id = :userId
              and (:active is null or (:active = true and m.leftAt is null)
                   or (:active = false and m.leftAt is not null))
              and (cast(:at as Instant) is null or
                   (m.joinedAt <= :at and (m.joinedAt < :at or m.id > :id)))
            order by m.joinedAt desc, m.id asc
            """)
    List<DepartmentMembership> history(UUID userId, Boolean active, Instant at, UUID id, Limit limit);

    /**
     * Comprueba si existe una pertenencia activa para la misma combinación de usuario, departamento y rol.
     *
     * @param userId       identificador del usuario
     * @param departmentId identificador del departamento
     * @param roleCode     código del rol departamental
     * @return true si ya existe una pertenencia activa con esa combinación
     */
    boolean existsByUserIdAndDepartmentIdAndRoleCodeAndLeftAtIsNull(UUID userId, UUID departmentId, RoleCode roleCode);

    /**
     * Consulta la última baja del mismo permiso bajo el bloqueo de la cuenta.
     *
     * @param userId       titular
     * @param departmentId unidad municipal
     * @param roleCode     permiso que se vuelve a conceder
     * @return fecha de la baja más reciente, si existe
     */
    @Query("""
            select max(m.leftAt) from DepartmentMembership m
            where m.user.id=:userId and m.department.id=:departmentId and m.role.code=:roleCode
            """)
    Optional<Instant> lastEnd(UUID userId, UUID departmentId, RoleCode roleCode);
}
