package es.grupo18.urbanpulse.organization.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.organization.model.DepartmentMembership;

/**
 * Repositorio JPA encargado de consultar las pertenencias departamentales de los usuarios, incluyendo sus datos de
 * departamento y rol. Permite recuperar las adscripciones de varios usuarios en una única consulta para evitar
 * consultas N+1 al construir respuestas paginadas.
 */
public interface DepartmentMembershipRepository extends JpaRepository<DepartmentMembership, UUID> {

    /**
     * Obtiene las pertenencias históricas y activas de un conjunto de usuarios. Carga el departamento y el rol
     * asociados para construir los DTO sin acceder posteriormente a relaciones lazy.
     *
     * @param userIds identificadores de los usuarios cuyas pertenencias se consultan
     * @return pertenencias ordenadas por fecha de alta descendente e identificador ascendente
     */
    @EntityGraph(attributePaths = { "department", "role" })
    @Query("""
            select membership
            from DepartmentMembership membership
            where membership.user.id in :userIds
            order by membership.joinedAt desc, membership.id asc
            """)
    List<DepartmentMembership> findAllForUsers(@Param("userIds") Collection<UUID> userIds);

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
