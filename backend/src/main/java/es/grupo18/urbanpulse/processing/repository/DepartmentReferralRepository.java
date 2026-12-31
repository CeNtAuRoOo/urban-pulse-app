package es.grupo18.urbanpulse.processing.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.processing.model.DepartmentReferral;

/** Consulta paginada del historial interno del expediente. */
public interface DepartmentReferralRepository extends JpaRepository<DepartmentReferral, UUID> {

    /** Etiquetas mínimas actuales de los destinos comunicables, resueltas en una sola consulta. */
    interface DepartmentLabel {
        /** {@return clave de destino compartida por todas sus derivaciones} */
        UUID getId();

        /** {@return nombre actual que se puede comunicar en el historial} */
        String getName();
    }

    /**
     * Obtiene una fila por destino. La fila 1001 solo sirve para rechazar el contexto completo.
     *
     * @param incident expediente del reporte autorizado
     * @param since    instante de asociación incluido en la consulta
     * @return identificador y nombre actual de cada destino en orden de UUID
     */
    @org.springframework.data.jpa.repository.Query(value = """
            select distinct d.id,d.name from department_referrals r join departments d on d.id=r.to_department_id
            where r.incident_id=:incident and r.referred_at>=:since order by d.id limit 1001
            """, nativeQuery = true)
    java.util.List<DepartmentLabel> visibleLabels(UUID incident, java.time.Instant since);

    /**
     * Recupera derivaciones del expediente en orden cronológico inverso.
     *
     * @param parent identificador del recurso ya autorizado
     * @param at     última fecha entregada o null al inicio
     * @param id     identificador de desempate
     * @param limit  tamaño solicitado más uno
     * @return hechos en orden descendente con sus relaciones de lectura
     */
    @EntityGraph(attributePaths = { "fromDepartment", "toDepartment", "referredBy" })
    @Query("""
            select item from DepartmentReferral item
            where item.incident.id = :parent
              and (cast(:at as Instant) is null or
                   (item.referredAt <= :at and (item.referredAt < :at or item.id < :id)))
            order by item.referredAt desc, item.id desc
            """)
    List<DepartmentReferral> history(UUID parent, Instant at, UUID id, Limit limit);

    /**
     * Consulta una decisión únicamente dentro de su expediente.
     *
     * @param id       decisión solicitada
     * @param incident expediente que actúa como padre
     * @return decisión del expediente, si existe
     */
    @EntityGraph(attributePaths = { "fromDepartment", "toDepartment", "referredBy" })
    Optional<DepartmentReferral> findByIdAndIncident_Id(UUID id, UUID incident);
}
