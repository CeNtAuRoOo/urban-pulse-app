package es.grupo18.urbanpulse.processing.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import es.grupo18.urbanpulse.processing.model.ReportInformationResponse;

/**
 * Persistencia histórica; todas las consultas públicas se acotan al padre en SQL.
 */
public interface ReportInformationResponseRepository extends JpaRepository<ReportInformationResponse, UUID> {

    /**
     * Devuelve página SQL con responsable, sin N+1.
     *
     * @param reportId padre autorizado
     * @param page     paginación y orden temporal estable
     * @return página SQL con responsable, sin N+1
     */
    @EntityGraph(attributePaths = { "respondedBy" })
    Page<ReportInformationResponse> findByReport_Id(UUID reportId, Pageable page);

    /**
     * Devuelve recurso de ese padre, nunca de otro.
     *
     * @param id       recurso anidado
     * @param reportId padre autorizado
     * @return recurso de ese padre, nunca de otro
     */
    @EntityGraph(attributePaths = { "respondedBy" })
    Optional<ReportInformationResponse> findByIdAndReport_Id(UUID id, UUID reportId);

    /**
     * Devuelve si ya fue consumida.
     *
     * @param reviewId solicitud exacta
     * @return si ya fue consumida
     */
    boolean existsByReview_Id(UUID reviewId);
}
