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

    /** Identidad de un hecho de seguimiento. Las derivaciones solo proyectan el destino público. */
    interface HistoryKey {
        /**
         * Identifica el origen de la entrada para ordenar empates.
         *
         * @return identificador del hecho original
         */
        UUID getId();

        /**
         * Fecha la entrada publicada en el historial.
         *
         * @return fecha pública del hecho
         */
        java.time.Instant getOccurredAt();

        /**
         * Vincula una derivación a su departamento visible.
         *
         * @return identificador de destino en una decisión departamental
         */
        UUID getDepartmentId();

        /**
         * Resuelve la etiqueta pública del departamento.
         *
         * @return nombre vigente del destino
         */
        String getDepartmentName();

        /**
         * Distingue la decisión departamental del evento auditado.
         *
         * @return discriminador del origen del hecho
         */
        String getKind();
    }

    /** Unión paginable de hechos individuales, prioridad y derivaciones desde la pertenencia actual. */
    String HISTORY = """
            select a.id,a.occurred_at as "occurredAt",null::uuid as "departmentId",
                null::text as "departmentName",'AUDIT' as kind from audit_events a
            where (a.resource_type='REPORT' and a.resource_id=:report and a.action in
                  ('REPORT_CREATED','REPORT_UPDATED','REPORT_REVIEWED','REPORT_INFORMATION_RESPONDED'))
               or (a.resource_type='INCIDENT' and a.resource_id=cast(:incident as text)
                    and a.action='INCIDENT_PRIORITY_CHANGED' and a.occurred_at>=:since)
            union all
            select r.id,r.referred_at,d.id,d.name,
                   case when r.from_department_id is null then 'DEPARTMENT_REFERRED' else 'DEPARTMENT_TRANSFERRED' end
            from department_referrals r join departments d on d.id=r.to_department_id
            where r.incident_id=:incident and r.referred_at>=:since
            """;

    /**
     * Pagina conjuntamente hechos comunicables sin duplicar la primera derivación.
     *
     * @param report   identificador textual del reporte
     * @param incident expediente operativo actual
     * @param since    fecha de incorporación
     * @param pageable tamaño y desplazamiento
     * @return claves y destino público de los hechos seleccionados
     */
    @Query(value = "select * from (" + HISTORY
            + ") h order by h.\"occurredAt\",h.id,h.kind", countQuery = "select count(*) from (" + HISTORY
                    + ") h", nativeQuery = true)
    Page<HistoryKey> tracking(String report, UUID incident, java.time.Instant since, Pageable pageable);

    /**
     * Hidrata solo los eventos de auditoría de la página seleccionada, incluido su actor.
     *
     * @param ids eventos de auditoría incluidos en la página pública
     * @return eventos con los actores necesarios para la proyección
     */
    @EntityGraph(attributePaths = "actor")
    java.util.List<AuditEvent> findByIdIn(java.util.Collection<UUID> ids);
}
