package es.grupo18.urbanpulse.organization.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.grupo18.urbanpulse.organization.model.Department;

/** Consultas del catálogo y bloqueos de fila compartidos con Invitaciones. */
public interface DepartmentRepository extends JpaRepository<Department, UUID> {

    /**
     * Bloquea la fila hasta el fin de la transacción para serializar PATCH y canjes.
     *
     * @param id UUID de la unidad
     * @return unidad bloqueada, o vacío
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Department d where d.id = :id")
    Optional<Department> findForUpdate(@Param("id") UUID id);

    /**
     * Aplica el predicado de actividad antes de ordenar y paginar las unidades.
     *
     * @param active actividad solicitada, o null para incluir todo el catálogo
     * @param page   posición y tamaño en base de datos
     * @return página ordenada y total bajo el mismo filtro
     */
    @Query("select x from Department x where (:active is null or x.active = :active) order by x.name, x.id")
    Page<Department> search(Boolean active, Pageable page);

    /**
     * Comprueba la ocupación del nombre sin distinguir mayúsculas.
     *
     * @param name nombre normalizado
     * @return true si existe
     */
    @Query("select (count(d) > 0) from Department d where lower(d.name) = lower(:name)")
    boolean existsByNameIgnoreCase(String name);

    /**
     * Comprueba la ocupación del código sin distinguir mayúsculas.
     *
     * @param code código normalizado
     * @return true si existe
     */
    @Query("select (count(d) > 0) from Department d where lower(d.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(String code);

    /**
     * Comprueba nombres ajenos a la unidad modificada.
     *
     * @param name nombre normalizado
     * @param id   unidad excluida
     * @return true si otra unidad usa el nombre
     */
    @Query("select (count(d) > 0) from Department d where lower(d.name) = lower(:name) and d.id <> :id")
    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

    /**
     * Comprueba códigos ajenos a la unidad modificada.
     *
     * @param code código normalizado
     * @param id   unidad excluida
     * @return true si otra unidad usa el código
     */
    @Query("select (count(d) > 0) from Department d where lower(d.code) = lower(:code) and d.id <> :id")
    boolean existsByCodeIgnoreCaseAndIdNot(String code, UUID id);

    /**
     * Se consulta bajo bloqueo de departamento sin bloquear las incidencias en orden inverso.
     *
     * @param id unidad que se intenta desactivar
     * @return true si tiene trabajo asignado distinto de CLOSED
     */
    @Query(value = "select exists(select from incidents where assigned_department_id=:id and status<>'CLOSED' and merged_into_id is null)", nativeQuery = true)
    boolean hasOpenIncidents(UUID id);
}
