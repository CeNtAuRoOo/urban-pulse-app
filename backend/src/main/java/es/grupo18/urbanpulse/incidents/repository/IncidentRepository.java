package es.grupo18.urbanpulse.incidents.repository;

import java.time.Instant;
import java.util.Collection;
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

    /** Ámbito técnico común a la bandeja, el expediente y la ejecución. */
    String WORK = """
            from active_work_technicians w join incidents i on i.id=w.incident_id
            join assignments a on a.id=w.assignment_id where w.user_id=:actor
            """;

    /**
     * Si el actor puede ejecutar el trabajo vigente de este expediente.
     *
     * @param actor cuenta autenticada
     * @param id    identificador solicitado
     * @return si el actor puede ejecutar el trabajo vigente de este expediente
     */
    @Query(value = "select exists(select from active_work_technicians where incident_id=:id and user_id=:actor)", nativeQuery = true)
    boolean executes(UUID actor, UUID id);

    /** Filtros comunes de selección y recuento. */
    String QUEUE = WORK + """
            and (cast(:status as text) is null or i.status=:status)
            and (cast(:priority as text) is null or i.priority=:priority)
            and (cast(:unit as uuid) is null or i.assigned_department_id=:unit)
            and (cast(:accepted as boolean) is null or (a.accepted_at is not null)=:accepted)
            """;

    /**
     * Claves ordenadas de trabajos que el actor puede ejecutar ahora.
     *
     * @param actor    cuenta autenticada
     * @param unit     departamento opcional
     * @param status   estado opcional
     * @param priority prioridad opcional
     * @param accepted filtro de aceptación
     * @param ordering orden de prioridad
     * @param pageable límites de página
     * @return claves ordenadas de trabajos que el actor puede ejecutar ahora
     */
    @Query(value = "select i.id " + QUEUE
            + """
                    order by case when :ordering='priority,asc' then array_position(array['LOW','MEDIUM','HIGH','CRITICAL'],cast(i.priority as text)) end asc,
                             case when :ordering='priority,desc' then array_position(array['LOW','MEDIUM','HIGH','CRITICAL'],cast(i.priority as text)) end desc,
                             a.assigned_at desc,i.id desc
                    """, countQuery = "select count(*) "
                    + QUEUE + " and cast(:ordering as text) is not null", nativeQuery = true)
    Page<UUID> assigned(UUID actor, UUID unit, String status, String priority, Boolean accepted, String ordering,
            Pageable pageable);

    /**
     * Existencia de trabajo, incluso después de retirarlo o reabrir.
     *
     * @param id identificador solicitado
     * @return existencia de trabajo, incluso después de retirarlo o reabrir
     */
    @Query(value = "select exists(select from assignments where incident_id=:id)", nativeQuery = true)
    boolean distributed(UUID id);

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

    /** Fecha de los hechos que preceden a la siguiente operación sobre el expediente i y su trabajo activo a. */
    String LAST_WORK_ACTIVITY = """
            greatest(i.updated_at, a.assigned_at, a.accepted_at,
                (select max(c.created_at) from incident_comments c where c.incident_id=i.id),
                (select max(greatest(e.created_at, e.deleted_at)) from work_evidence e where e.assignment_id=a.id))
            """;

    /**
     * Obtiene el límite temporal de expedientes ya bloqueados, incluidos los hechos sin cambio de versión.
     *
     * @param ids uno o más expedientes que participan en la operación
     * @return fecha del hecho más reciente
     */
    @Query(value = "select max(" + LAST_WORK_ACTIVITY + """
            ) from incidents i left join assignments a on a.incident_id=i.id and a.ended_at is null
            where i.id in (:ids)
            """, nativeQuery = true)
    Instant latestWorkActivity(Collection<UUID> ids);

    /**
     * Incluye la cuenta y el episodio vigente del actor tras bloquear el expediente y la topología.
     *
     * @param id expediente bloqueado
     * @param actor cuenta que realiza la operación
     * @return fecha más reciente que debe preceder a la escritura
     */
    @Query(value = "select greatest(" + LAST_WORK_ACTIVITY + """
                , u.updated_at, w.eligibility_floor, m.joined_at)
            from incidents i join users u on u.id=:actor
            left join assignments a on a.incident_id=i.id and a.ended_at is null
            left join active_work_technicians w on w.assignment_id=a.id and w.user_id=u.id
            left join department_memberships m on m.department_id=i.assigned_department_id and m.user_id=u.id
                and m.role_code='DEPARTMENT_COORDINATOR' and m.left_at is null
            where i.id=:id
            """, nativeQuery = true)
    Instant latestActorActivity(UUID id, UUID actor);

    /**
     * Referencias operativas que sobreviven al traslado del último miembro.
     *
     * @param id origen vacío con bloqueo de escritura
     * @return true si debe conservarse un archivo para preservar el historial o referencias
     */
    @Query(value = """
            select exists(select from priority_decisions where incident_id=:id)
                or exists(select from department_referrals where incident_id=:id)
                or exists(select from incident_comments where incident_id=:id)
                or exists(select from incident_status_changes where incident_id=:id)
                or exists(select from incidents where merged_into_id=:id)
                or exists(select from audit_events where resource_type='INCIDENT' and resource_id=cast(:id as text))
            """, nativeQuery = true)
    boolean needsArchive(UUID id);

}
