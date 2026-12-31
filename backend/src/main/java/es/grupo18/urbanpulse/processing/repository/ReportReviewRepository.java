package es.grupo18.urbanpulse.processing.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.processing.model.ReportReview;

/**
 * Persistencia histórica; todas las consultas públicas se acotan al padre en SQL.
 */
public interface ReportReviewRepository extends JpaRepository<ReportReview, UUID> {

    /**
     * Recupera las revisiones del reporte a partir de la última revisión entregada.
     *
     * @param parent identificador del recurso ya autorizado
     * @param at     última fecha entregada o null al inicio
     * @param id     identificador de desempate
     * @param limit  tamaño solicitado más uno
     * @return hechos en orden descendente con sus relaciones de lectura
     */
    @EntityGraph(attributePaths = { "reviewedBy" })
    @Query("""
            select item from ReportReview item
            where item.report.id = :parent
              and (cast(:at as Instant) is null or
                   (item.reviewedAt <= :at and (item.reviewedAt < :at or item.id < :id)))
            order by item.reviewedAt desc, item.id desc
            """)
    List<ReportReview> history(UUID parent, Instant at, UUID id, Limit limit);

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
