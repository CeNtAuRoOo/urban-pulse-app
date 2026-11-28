package es.grupo18.urbanpulse.incidents.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.incidents.model.Incident;

/**
 * Consultas paginadas SQL con relaciones to-one; nunca pagina colecciones en memoria.
 */
public interface IncidentRepository extends JpaRepository<Incident, UUID> {

    /**
     * Espera la fila operativa antes de cargar proyecciones de miembros en otra sentencia.
     *
     * @param id expediente observado mediante consulta escalar
     * @return identidad bloqueada
     */
    @Query(value = "select id from incidents where id=:id for update", nativeQuery = true)
    Optional<UUID> lockParentKey(UUID id);

    /**
     * Carga relaciones to-one para detalle y precondición sin consultas lazy posteriores. La visibilidad se comprueba
     * en el servicio, no en este método.
     *
     * @param id identidad solicitada
     * @return entidad con relaciones del DTO, o vacío si no existe
     */
    @Override
    @EntityGraph(attributePaths = { "category", "assignedDepartment" })
    Optional<Incident> findById(UUID id);

    /** Predicado compartido por página y total en ambas bandejas. */
    String DIRECTORY = """
            from incidents i where i.merged_into_id is null
            and (cast(:status as text) is null or i.status=:status)
            and (cast(:priority as text) is null or i.priority=:priority)
            and (cast(:category as uuid) is null or i.category_id=:category)
            and (cast(:unit as uuid) is null or i.assigned_department_id=:unit)
            and (cast(:unassigned as boolean) is null or (i.assigned_department_id is null)=:unassigned)
            and (cast(:start as timestamptz) is null or i.created_at>=:start)
            and (cast(:endAt as timestamptz) is null or i.created_at<=:endAt)
            and (not :departmental or exists(select from department_memberships m join departments d on d.id=m.department_id
                where d.active and m.department_id=i.assigned_department_id and m.left_at is null
                and m.role_code='DEPARTMENT_COORDINATOR' and m.user_id=:actor))
            and (not (:complete or :ready) or (i.status='PENDING' and i.assigned_department_id is null
                and exists(select from reports r where r.incident_id=i.id and r.status='VALIDATED')
                and not exists(select from reports r where r.incident_id=i.id and r.status in ('REPORTED','AWAITING_INFORMATION'))))
            and (not :ready or (i.priority is not null and exists(select from categories where active)
                and not exists(select from reports r where r.incident_id=i.id and r.reporter_user_id=:actor and r.status<>'REJECTED')))
            """;

    /**
     * Ordena claves únicas antes de hidratar las relaciones de la página.
     *
     * @param actor        cuenta consultante
     * @param departmental restringe la consulta a departamentos coordinados
     * @param unit         UUID del departamento opcional
     * @param unassigned   presencia o ausencia de departamento, si se especifica
     * @param complete     exige revisión completada
     * @param ready        aplica preparación y conflicto de interés de la entrega
     * @param status       estado operativo opcional
     * @param priority     nivel opcional
     * @param category     clasificación opcional
     * @param start        inicio inclusivo
     * @param endAt        fin inclusivo
     * @param ordering     dirección de orden de prioridad o cadena vacía
     * @param pageable     página y tamaño
     * @return identificadores de los expedientes y total autorizado
     */
    @Query(value = "select i.id " + DIRECTORY
            + """
                    order by case when :ordering='priority,asc' then array_position(array['LOW','MEDIUM','HIGH','CRITICAL'],cast(i.priority as text)) end asc nulls last,
                             case when :ordering='priority,desc' then array_position(array['LOW','MEDIUM','HIGH','CRITICAL'],cast(i.priority as text)) end desc nulls last,
                             i.created_at desc,i.id desc
                    """, countQuery = "select count(*) "
                    + DIRECTORY + " and cast(:ordering as text) is not null", nativeQuery = true)
    Page<UUID> directory(UUID actor, boolean departmental, UUID unit, Boolean unassigned, boolean complete,
            boolean ready, String status, String priority, UUID category, java.time.Instant start,
            java.time.Instant endAt, String ordering, Pageable pageable);

    /**
     * Recupera las relaciones necesarias de la página ya autorizada.
     *
     * @param ids expedientes incluidos en la página SQL
     * @return expedientes con categoría y unidad cargadas
     */
    @EntityGraph(attributePaths = { "category", "assignedDepartment" })
    java.util.List<Incident> findByIdIn(java.util.Collection<UUID> ids);

    /**
     * Comprueba la coordinación vigente en el catálogo departamental.
     *
     * @param actor      usuario consultante
     * @param department unidad actual
     * @return true si hay una pertenencia vigente de coordinación en una unidad activa
     */
    @Query(value = """
            select exists(select from department_memberships m join departments d on d.id=m.department_id
                where m.department_id=:department and m.user_id=:actor and m.left_at is null
                and m.role_code='DEPARTMENT_COORDINATOR' and d.active)
            """, nativeQuery = true)
    boolean coordinates(UUID actor, UUID department);

    /**
     * Bloquea ambas identidades sin materializar contadores anteriores a la espera.
     *
     * @param source origen observado
     * @param target destino elegido
     * @return identidades encontradas tras la espera, en orden UUID
     */
    @Query(value = "select id from incidents where id in (:source,:target) order by id for update", nativeQuery = true)
    java.util.List<UUID> lockPair(UUID source, UUID target);

    /**
     * Referencias operativas que sobreviven al traslado del último miembro.
     *
     * @param id origen vacío con bloqueo de escritura
     * @return true si debe conservarse un archivo para preservar el historial o referencias
     */
    @Query(value = """
            select exists(select from priority_decisions where incident_id=:id)
                or exists(select from department_referrals where incident_id=:id)
                or exists(select from incident_status_changes where incident_id=:id)
                or exists(select from incidents where merged_into_id=:id)
                or exists(select from audit_events where resource_type='INCIDENT' and resource_id=cast(:id as text))
            """, nativeQuery = true)
    boolean needsArchive(UUID id);

}
