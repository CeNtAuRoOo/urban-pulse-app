package es.grupo18.urbanpulse.processing.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.processing.model.PriorityDecision;

/**
 * Persistencia histórica; todas las consultas públicas se acotan al padre en SQL.
 */
public interface PriorityDecisionRepository extends JpaRepository<PriorityDecision, UUID> {

    /**
     * Recupera las decisiones de una incidencia desde el ancla temporal exclusiva.
     *
     * @param parent identificador del recurso ya autorizado
     * @param at     última fecha entregada o null al inicio
     * @param id     identificador de desempate
     * @param limit  tamaño solicitado más uno
     * @return hechos en orden descendente con sus relaciones de lectura
     */
    @EntityGraph(attributePaths = { "decidedBy" })
    @Query("""
            select item from PriorityDecision item
            where item.incident.id = :parent
              and (cast(:at as Instant) is null or
                   (item.decidedAt <= :at and (item.decidedAt < :at or item.id < :id)))
            order by item.decidedAt desc, item.id desc
            """)
    List<PriorityDecision> history(UUID parent, Instant at, UUID id, Limit limit);

    /**
     * Devuelve recurso de ese padre, nunca de otro.
     *
     * @param id         recurso anidado
     * @param incidentId padre autorizado
     * @return recurso de ese padre, nunca de otro
     */
    @EntityGraph(attributePaths = { "decidedBy" })
    Optional<PriorityDecision> findByIdAndIncident_Id(UUID id, UUID incidentId);
}
