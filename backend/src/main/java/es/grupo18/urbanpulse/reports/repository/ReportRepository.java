package es.grupo18.urbanpulse.reports.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;

/**
 * Consultas paginadas SQL con relaciones to-one; nunca pagina colecciones en memoria.
 */
public interface ReportRepository extends JpaRepository<Report, UUID> {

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

    /** Campos de la bandeja y de los reportes propios sin hidratar el texto ni el informante. */
    String SUMMARY = """
            select new es.grupo18.urbanpulse.reports.repository.ReportRow(
                r.id, i.id, r.title, c, r.location, r.status, i.priority, r.createdAt, r.updatedAt, r.version)
            from Report r join r.incident i left join i.category c
            """;

    /**
     * Proyecta los campos del listado administrativo y cuenta solo reportes del mismo ámbito.
     *
     * @param status     estado autorizado, opcional
     * @param incidentId expediente específico o null para el listado global
     * @param fromDate   inicio inclusivo en microsegundos
     * @param toDate     fin inclusivo en microsegundos
     * @param page       desplazamiento y tamaño validados
     * @return selección con total derivado de los mismos predicados
     */
    @Query(SUMMARY + """
            where (:status is null or r.status = :status)
              and (:incidentId is null or i.id = :incidentId)
              and (cast(:fromDate as Instant) is null or r.createdAt >= :fromDate)
              and (cast(:toDate as Instant) is null or r.createdAt <= :toDate)
            order by r.createdAt desc, r.id desc
            """)
    Page<ReportRow> directory(ReportStatus status, UUID incidentId, Instant fromDate, Instant toDate, Pageable page);

    /**
     * Recupera los reportes del titular sin contar el historial ni cargar entidades relacionadas.
     *
     * @param reporter titular autenticado
     * @param at       última fecha entregada o null al inicio
     * @param id       UUID de desempate
     * @param limit    tamaño más una fila para decidir si hay continuación
     * @return tramo de reportes propios sin contar todo el histórico
     */
    @Query(SUMMARY + """
            where r.reporter.id = :reporter
              and (cast(:at as Instant) is null or
                   (r.createdAt <= :at and (r.createdAt < :at or r.id < :id)))
            order by r.createdAt desc, r.id desc
            """)
    List<ReportRow> mine(UUID reporter, Instant at, UUID id, Limit limit);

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
