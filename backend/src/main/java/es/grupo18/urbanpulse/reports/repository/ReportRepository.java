package es.grupo18.urbanpulse.reports.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Consultas paginadas SQL con relaciones to-one; nunca pagina colecciones en memoria.
 */
public interface ReportRepository extends JpaRepository<Report, UUID>, JpaSpecificationExecutor<Report> {

    /**
     * Serializa altas y bajas de evidencias entre instancias sobre la fila padre. No carga joins opcionales que
     * PostgreSQL no pueda bloquear.
     *
     * @param id reporte a bloquear dentro de la transacción del servicio
     * @return fila bloqueada, o vacío
     */
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Report i where i.id = :id")
    Optional<Report> lockById(@Param("id") UUID id);

    /**
     * Carga relaciones to-one para detalle y precondición sin consultas lazy posteriores. La visibilidad se comprueba
     * en el servicio, no en este método.
     *
     * @param id identidad solicitada
     * @return entidad con relaciones del DTO, o vacío si no existe
     */
    @Override
    @EntityGraph(attributePaths = { "reporter", "incident.category", "incident.assignedDepartment" })
    Optional<Report> findById(UUID id);

    /**
     * Pagina sin fetch de colecciones; el catálogo se carga para los resúmenes.
     *
     * @param spec     filtros SQL de titularidad, estado, categoría y fechas
     * @param pageable límites y orden estable resueltos por el servicio
     * @return página filtrada en SQL, sin N+1 de categoría y sin cargar roles
     */
    @Override
    @EntityGraph(attributePaths = { "incident.category" })
    Page<Report> findAll(Specification<Report> spec, Pageable pageable);

    /**
     * Lee la identidad del padre antes del bloqueo para poder comprobarla de nuevo después de la espera.
     *
     * @param id reporte a modificar
     * @return referencia escalar sin precargar entidades
     */
    @Query("select r.incident.id from Report r where r.id = :id")
    Optional<UUID> parentId(UUID id);

    /**
     * Comprueba si el expediente ya tiene un reporte en el estado indicado.
     *
     * @param incidentId expediente bloqueado
     * @param status     estado buscado
     * @return si hay algún miembro en ese estado
     */
    boolean existsByIncident_IdAndStatus(UUID incidentId, ReportStatus status);

    /**
     * Comprueba en una sola consulta si queda algún reporte por revisar antes de derivar o cerrar.
     *
     * @param incidentId expediente bloqueado
     * @return true si hay un reporte recibido o en espera de información
     */
    @Query(value = """
            select exists(select from reports where incident_id=:incidentId
                and status in ('REPORTED','AWAITING_INFORMATION'))
            """, nativeQuery = true)
    boolean hasPendingReviews(UUID incidentId);

    /**
     * Detecta conflictos de interés por titularidad en los estados computables.
     *
     * @param incidentId expediente
     * @param reporterId actor
     * @param status     estado excluido
     * @return conflicto de interés
     */
    boolean existsByIncident_IdAndReporter_IdAndStatusNot(UUID incidentId, UUID reporterId, ReportStatus status);
}
