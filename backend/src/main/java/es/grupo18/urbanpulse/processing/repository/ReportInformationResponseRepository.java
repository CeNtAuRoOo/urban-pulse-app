package es.grupo18.urbanpulse.processing.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.processing.model.ReportInformationResponse;

/**
 * Persistencia histórica; todas las consultas públicas se acotan al padre en SQL.
 */
public interface ReportInformationResponseRepository extends JpaRepository<ReportInformationResponse, UUID> {

    /**
     * Recupera las respuestas de un reporte desde el ancla temporal exclusiva.
     *
     * @param parent identificador del recurso ya autorizado
     * @param at     última fecha entregada o null al inicio
     * @param id     identificador de desempate
     * @param limit  tamaño solicitado más uno
     * @return hechos en orden descendente con sus relaciones de lectura
     */
    @EntityGraph(attributePaths = { "respondedBy" })
    @Query("""
            select item from ReportInformationResponse item
            where item.report.id = :parent
              and (cast(:at as Instant) is null or
                   (item.respondedAt <= :at and (item.respondedAt < :at or item.id < :id)))
            order by item.respondedAt desc, item.id desc
            """)
    List<ReportInformationResponse> history(UUID parent, Instant at, UUID id, Limit limit);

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
