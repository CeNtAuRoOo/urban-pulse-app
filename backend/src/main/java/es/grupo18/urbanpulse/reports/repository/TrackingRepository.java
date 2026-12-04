package es.grupo18.urbanpulse.reports.repository;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import es.grupo18.urbanpulse.reports.model.Report;

/** Selecciona únicamente los hechos comunicables de la asociación vigente. */
public interface TrackingRepository extends Repository<Report, UUID> {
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
        Instant getOccurredAt();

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
         * Identifica un evento de auditoría, una decisión departamental o una transición comunicable.
         *
         * @return discriminador del origen del hecho
         */
        String getKind();
    }

    /** Hechos del reporte y decisiones de prioridad, derivación y ejecución desde la asociación vigente. */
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
            union all
            select c.id,c.changed_at,null::uuid,null::text,
                   case when c.from_status='RESOLVED' and c.to_status='ASSIGNED_TO_DEPARTMENT' then 'REOPENED'
                        else c.to_status end
            from incident_status_changes c where c.incident_id=:incident and c.changed_at>=:since
              and c.from_status <> 'PENDING'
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
    Page<HistoryKey> tracking(String report, UUID incident, Instant since, Pageable pageable);

}
