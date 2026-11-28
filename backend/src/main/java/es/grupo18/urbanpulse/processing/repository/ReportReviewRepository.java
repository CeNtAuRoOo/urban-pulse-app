package es.grupo18.urbanpulse.processing.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import es.grupo18.urbanpulse.processing.model.ReportReview;

/**
 * Persistencia histórica; todas las consultas públicas se acotan al padre en SQL.
 */
public interface ReportReviewRepository extends JpaRepository<ReportReview, UUID> {

    /**
     * Devuelve página SQL con responsable, sin N+1.
     *
     * @param reportId padre autorizado
     * @param page     paginación y orden temporal estable
     * @return página SQL con responsable, sin N+1
     */
    @EntityGraph(attributePaths = { "reviewedBy" })
    Page<ReportReview> findByReport_Id(UUID reportId, Pageable page);

    /**
     * Devuelve recurso de ese padre, nunca de otro.
     *
     * @param id       recurso anidado
     * @param reportId padre autorizado
     * @return recurso de ese padre, nunca de otro
     */
    @EntityGraph(attributePaths = { "reviewedBy" })
    Optional<ReportReview> findByIdAndReport_Id(UUID id, UUID reportId);

    /**
     * Devuelve última revisión histórica.
     *
     * @param reportId padre autorizado
     * @return última revisión histórica
     */
    Optional<ReportReview> findFirstByReport_IdOrderByReviewedAtDescIdDesc(UUID reportId);
}
