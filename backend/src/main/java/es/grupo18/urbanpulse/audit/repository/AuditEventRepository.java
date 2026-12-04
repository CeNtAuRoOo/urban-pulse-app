package es.grupo18.urbanpulse.audit.repository;

import java.util.Collection;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.audit.model.AuditEvent;

/**
 * Persistencia transaccional de auditoría; sin endpoints de lectura en este módulo.
 */
public interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    /**
     * Filtra antes de paginar y carga solo el actor to-one, sin roles ni pertenencias.
     *
     * @param resourceType tipo lógico exacto
     * @param resourceId   identidad exacta del recurso
     * @param actions      lista cerrada de acciones visibles elegida por el caso de uso
     * @param pageable     límites y orden explícitos
     * @return eventos permitidos, sin mezclar recursos ni acciones internas
     */
    @EntityGraph(attributePaths = "actor")
    Page<AuditEvent> findByResourceTypeAndResourceIdAndActionIn(String resourceType, String resourceId,
            Collection<String> actions, Pageable pageable);

    /**
     * Pagina conjuntamente los hechos del reporte y las prioridades visibles desde su incorporación.
     *
     * @param report   reporte autorizado
     * @param incident expediente actual, o null sin seguimiento
     * @param since    fecha de incorporación
     * @param pageable orden y ventana
     * @return página y total con idéntico predicado
     */
    @EntityGraph(attributePaths = "actor")
    @Query("""
            select e from AuditEvent e where
            (e.resourceType = 'REPORT' and e.resourceId = :report and e.action in
                ('REPORT_CREATED','REPORT_UPDATED','REPORT_REVIEWED','REPORT_INFORMATION_RESPONDED'))
            or (e.resourceType = 'INCIDENT' and e.resourceId = :incident
                and e.action = 'INCIDENT_PRIORITY_CHANGED' and e.occurredAt >= :since)
            """)
    Page<AuditEvent> reportHistory(String report, String incident, java.time.Instant since, Pageable pageable);

    /**
     * Hidrata solo los eventos de auditoría de la página seleccionada, incluido su actor.
     *
     * @param ids eventos de auditoría incluidos en la página pública
     * @return eventos con los actores necesarios para la proyección
     */
    @EntityGraph(attributePaths = "actor")
    java.util.List<AuditEvent> findByIdIn(java.util.Collection<UUID> ids);
}
