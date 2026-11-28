package es.grupo18.urbanpulse.processing.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import es.grupo18.urbanpulse.processing.model.DepartmentReferral;

/** Consulta paginada del historial interno del expediente. */
public interface DepartmentReferralRepository extends JpaRepository<DepartmentReferral, UUID> {

    /**
     * Consulta las decisiones con las unidades y el actor del catálogo actual.
     *
     * @param incident expediente autorizado
     * @param pageable orden, número de página y tamaño
     * @return decisiones del expediente
     */
    @EntityGraph(attributePaths = { "fromDepartment", "toDepartment", "referredBy" })
    Page<DepartmentReferral> findByIncident_Id(UUID incident, Pageable pageable);

    /**
     * Consulta una decisión únicamente dentro de su expediente.
     *
     * @param id       decisión solicitada
     * @param incident expediente que actúa como padre
     * @return decisión del expediente, si existe
     */
    @EntityGraph(attributePaths = { "fromDepartment", "toDepartment", "referredBy" })
    Optional<DepartmentReferral> findByIdAndIncident_Id(UUID id, UUID incident);
}
