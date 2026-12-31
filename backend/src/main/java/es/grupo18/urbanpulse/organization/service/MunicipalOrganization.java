package es.grupo18.urbanpulse.organization.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.EditTeamRequest;
import es.grupo18.urbanpulse.organization.dto.EndedMembershipDTO;
import es.grupo18.urbanpulse.organization.dto.TechnicianDTO;
import es.grupo18.urbanpulse.organization.model.CatalogFields;
import es.grupo18.urbanpulse.organization.model.Team;
import es.grupo18.urbanpulse.organization.model.TeamMembership;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.security.AccountAccess;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/** Administración contextual de equipos y episodios. Cada escritura valida el ámbito bajo bloqueo. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MunicipalOrganization {
    private final JdbcClient sql;
    private final UserRepository users;
    private final MunicipalCatalog catalog;
    private final Clock clock;
    private final AuditRecorder recorder;

    /** Conecta la autorización, el catálogo SQL y el reloj de negocio. */
    MunicipalOrganization(JdbcClient sql, UserRepository users, MunicipalCatalog catalog, Clock clock,
            AuditRecorder recorder) {
        this.recorder = recorder;
        this.sql = sql;
        this.users = users;
        this.catalog = catalog;
        this.clock = clock;
    }

    /**
     * Ámbito solicitado por una sesión ya autenticada.
     *
     * @param actor      sujeto del JWT
     * @param version    versión de sesión presentada
     * @param department departamento de la ruta
     */
    public record Scope(UUID actor, long version, UUID department) {
    }

    /**
     * Obtiene equipos por nombre e identidad.
     *
     * @param scope    sesión y departamento de la ruta
     * @param page     página desde uno
     * @param pageSize tamaño máximo de la página
     * @param active   filtro de vigencia
     * @param eligible filtro de disponibilidad
     * @return página autorizada con los filtros aplicados
     */
    public OffsetPage<Team> teams(Scope scope, int page, int pageSize, Boolean active, Boolean eligible) {
        departmentAccess(scope, false);
        return catalog.teams(scope.department(), new MunicipalCatalog.Filter(page, pageSize, active, eligible));
    }

    /**
     * Obtiene técnicos, incluidos episodios finalizados cuando el filtro lo permite.
     *
     * @param scope    sesión y departamento de la ruta
     * @param page     página desde uno
     * @param pageSize tamaño máximo de la página
     * @param active   filtro de vigencia
     * @param eligible filtro de disponibilidad
     * @return página autorizada con los filtros aplicados
     */
    public OffsetPage<TechnicianDTO> technicians(Scope scope, int page, int pageSize, Boolean active,
            Boolean eligible) {
        departmentAccess(scope, false);
        return catalog.technicians(scope.department(), new MunicipalCatalog.Filter(page, pageSize, active, eligible));
    }

    /**
     * Consulta un equipo bajo su padre exacto.
     *
     * @param scope sesión y departamento de la ruta
     * @param team  identificador de equipo
     * @return recurso bajo el departamento indicado
     */
    public Team team(Scope scope, UUID team) {
        departmentAccess(scope, false);
        return findTeam(scope.department(), team);
    }

    /**
     * Consulta la composición histórica de un equipo.
     *
     * @param scope    sesión y departamento de la ruta
     * @param team     identificador de equipo
     * @param page     página desde uno
     * @param pageSize tamaño máximo de la página
     * @param active   filtro de vigencia
     * @param eligible filtro de disponibilidad
     * @return página autorizada con los filtros aplicados
     */
    public OffsetPage<TeamMembership> members(Scope scope, UUID team, int page, int pageSize, Boolean active,
            Boolean eligible) {
        departmentAccess(scope, false);
        findTeam(scope.department(), team);
        return catalog.members(scope.department(), team, new MunicipalCatalog.Filter(page, pageSize, active, eligible));
    }

    /**
     * Recupera un episodio bajo su departamento y equipo.
     *
     * @param scope  sesión y departamento de la ruta
     * @param team   identificador de equipo
     * @param member identificador de la adscripción
     * @return recurso bajo el departamento indicado
     */
    public TeamMembership member(Scope scope, UUID team, UUID member) {
        departmentAccess(scope, false);
        return findMember(scope.department(), team, member);
    }

    /**
     * Crea un equipo que puede permanecer vacío.
     *
     * @param scope   sesión y departamento de la ruta
     * @param request datos de catálogo
     * @return recurso bajo el departamento indicado
     */
    @Transactional
    public Team create(Scope scope, CreateDepartmentRequest request) {
        var access = start(scope, null);
        access.requireWrite(false);
        CatalogFields fields = fields(request.name(), request.code(), request.description());
        Timestamp at = Timestamp.from(BusinessTime.after(clock.instant(), access.createdAt()));
        UUID id;
        try {
            id = sql.sql("""
                    insert into teams(department_id,name,code,description,active,created_at,updated_at)
                    values(?,?,?,?,?,?,?) returning id
                    """).params(scope.department(), fields.name(), fields.code(), fields.description(),
                    !Boolean.FALSE.equals(request.active()), at, at).query(UUID.class).single();
        } catch (DuplicateKeyException duplicate) {
            if (!UniqueViolation.matches(duplicate, "teams_department_name", "teams_department_id_code_key"))
                throw duplicate;
            throw conflict("TEAM_DUPLICATE", "El departamento ya utiliza ese nombre o código.");
        }
        var created = findTeam(scope.department(), id);
        recorder.record("TEAM_CREATED", "TEAM", id, scope.actor(), null, null, created.updatedAt(),
                Map.of("departmentId", scope.department().toString(), "active", String.valueOf(created.active()),
                        "version", String.valueOf(created.version())));
        return created;
    }

    /**
     * Aplica el parche solo a la versión observada. Un parche sin cambio conserva versión y fecha.
     *
     * @param scope   sesión y departamento de la ruta
     * @param id      identificador de equipo
     * @param request datos de catálogo
     * @return recurso bajo el departamento indicado
     */
    @Transactional
    public Team edit(Scope scope, UUID id, EditTeamRequest request) {
        var access = start(scope, null);
        lockTeam(scope.department(), id);
        access.requireWrite(false);
        Team team = findTeam(scope.department(), id);
        if (request.expectedVersion() == null || request.expectedVersion() < 0 || (request.name() == null
                && request.code() == null && request.description() == null && request.active() == null)) {
            throw invalid("Indica una versión válida y al menos un campo.");
        }
        if (request.expectedVersion() != team.version()) {
            throw conflict("TEAM_VERSION_CONFLICT", "La versión del equipo ha cambiado.");
        }
        CatalogFields fields = fields(Objects.requireNonNullElse(request.name(), team.name()),
                Objects.requireNonNullElse(request.code(), team.code()),
                request.description() == null ? team.description() : request.description());
        boolean active = Objects.requireNonNullElse(request.active(), team.active());
        if (team.active() && !active && exists("select 1 from assignments where team_id=? and ended_at is null", id)) {
            throw occupied();
        }
        if (fields.name().equals(team.name()) && fields.code().equals(team.code())
                && Objects.equals(fields.description(), team.description()) && active == team.active()) {
            return team;
        }
        try {
            sql.sql("update teams set name=?,code=?,description=?,active=?,updated_at=?,version=version+1 where id=?")
                    .params(fields.name(), fields.code(), fields.description(), active,
                            Timestamp.from(BusinessTime.after(clock.instant(), editFloor(team, active))), id)
                    .update();
        } catch (DuplicateKeyException duplicate) {
            if (!UniqueViolation.matches(duplicate, "teams_department_name", "teams_department_id_code_key"))
                throw duplicate;
            throw conflict("TEAM_DUPLICATE", "El departamento ya utiliza ese nombre o código.");
        }
        var changed = findTeam(scope.department(), id);
        var changes = CatalogChanges.details(team.active(), changed.active(), !team.name().equals(changed.name()),
                !team.code().equals(changed.code()), !Objects.equals(team.description(), changed.description()));
        changes.put("departmentId", scope.department().toString());
        changes.put("version", String.valueOf(changed.version()));
        recorder.record("TEAM_UPDATED", "TEAM", id, scope.actor(), null, null, changed.updatedAt(), changes);
        return changed;
    }

    /** Una baja efectiva sigue a las adscripciones y al último trabajo del equipo. */
    private Instant editFloor(Team team, boolean active) {
        if (active || !team.active()) {
            return team.updatedAt();
        }
        return sql.sql("""
                select greatest(t.updated_at, last_team_work(t.id, t.created_at),
                    (select max(coalesce(left_at, joined_at)) from team_memberships where team_id=t.id))
                from teams t where t.id=?
                """).param(team.id()).query(Timestamp.class).single().toInstant();
    }

    /**
     * Incorpora el episodio técnico indicado y conserva las altas anteriores.
     *
     * @param scope   sesión y departamento de la ruta
     * @param teamId  identificador de equipo
     * @param episode episodio departamental
     * @return recurso bajo el departamento indicado
     */
    @Transactional
    public TeamMembership join(Scope scope, UUID teamId, UUID episode) {
        var access = start(scope, episode);
        lockTeam(scope.department(), teamId);
        access.requireWrite(false);
        if (episode == null) {
            throw invalid("Indica el episodio departamental.");
        }
        Team team = findTeam(scope.department(), teamId);
        if (sql.sql("select id from department_memberships where department_id=? and id=? for update")
                .params(scope.department(), episode).query(UUID.class).optional().isEmpty()) {
            throw missing();
        }
        if (!team.active() || !exists("select 1 from municipal_technicians where id=? and eligible", episode)) {
            throw invalid("El alta requiere un equipo y un episodio técnico elegibles.");
        }
        var previous = sql.sql("""
                select greatest(d.joined_at, t.updated_at,
                    (select max(left_at) from team_memberships where team_id=t.id and department_membership_id=d.id))
                from department_memberships d cross join teams t where d.id=? and t.id=?
                """).params(episode, teamId).query(Timestamp.class).single().toInstant();
        UUID id;
        try {
            id = sql.sql("""
                    insert into team_memberships(department_id,team_id,department_membership_id,joined_by,joined_at)
                    values(?,?,?,?,?) returning id
                    """).params(scope.department(), teamId, episode, scope.actor(),
                    Timestamp.from(BusinessTime.after(clock.instant(), previous))).query(UUID.class).single();
        } catch (DuplicateKeyException duplicate) {
            if (!UniqueViolation.matches(duplicate, "team_memberships_current"))
                throw duplicate;
            throw conflict("TEAM_MEMBERSHIP_DUPLICATE", "El episodio ya pertenece al equipo.");
        }
        var joined = findMember(scope.department(), teamId, id);
        membershipEvent(scope, "TEAM_MEMBERSHIP_STARTED", joined, joined.joinedAt());
        return joined;
    }

    /**
     * Finaliza una adscripción siempre que el equipo pueda conservar su trabajo.
     *
     * @param scope  sesión y departamento de la ruta
     * @param teamId identificador de equipo
     * @param member identificador de la adscripción
     * @return recurso bajo el departamento indicado
     */
    @Transactional
    public TeamMembership leave(Scope scope, UUID teamId, UUID member) {
        users.lockAccountAdministration();
        UUID episode = sql.sql("select department_membership_id from team_memberships where team_id=? and id=?")
                .params(teamId, member).query(UUID.class).optional().orElse(null);
        lockAccounts(scope, episode);
        var access = departmentAccess(scope, true);
        lockTeam(scope.department(), teamId);
        TeamMembership current = findMember(scope.department(), teamId, member);
        access.requireWrite(false);
        if (!current.active()) {
            throw conflict("MEMBERSHIP_ALREADY_ENDED", "La adscripción ya ha finalizado.");
        }
        guardTeams(episode, teamId);
        Instant floor = sql.sql("select member_activity(?)").param(member).query(Timestamp.class).single().toInstant();
        var at = Timestamp.from(BusinessTime.after(clock.instant(), floor));
        sql.sql("update team_memberships set left_at=?,ended_by=? where id=?").params(at, scope.actor(), member)
                .update();
        membershipEvent(scope, "TEAM_MEMBERSHIP_ENDED", current, at.toInstant());
        return findMember(scope.department(), teamId, member);
    }

    /**
     * Revoca un único permiso y sus adscripciones en el mismo instante, incluso en un departamento inactivo.
     *
     * @param scope   sesión y departamento de la ruta
     * @param episode episodio departamental
     * @return recurso bajo el departamento indicado
     */
    @Transactional
    public EndedMembershipDTO end(Scope scope, UUID episode) {
        users.lockAccountAdministration();
        lockAccounts(scope, episode);
        var access = departmentAccess(scope, true);
        sql.sql("""
                select count(*) from (select id from teams where department_id=? and id in (
                    select team_id from team_memberships where department_membership_id=? and left_at is null)
                order by id for update) locked
                """).params(scope.department(), episode).query(Long.class).single();
        var current = sql.sql("select * from department_memberships where department_id=? and id=? for update")
                .params(scope.department(), episode).query(EndedMembershipDTO.class).optional()
                .orElseThrow(MunicipalOrganization::missing);
        access.requireWrite(true);
        if (current.leftAt() != null) {
            throw conflict("DEPARTMENT_MEMBERSHIP_CANNOT_END", "La pertenencia ya ha finalizado.");
        }
        if (exists("select 1 from assignments where department_membership_id=? and ended_at is null", episode)) {
            throw occupied();
        }
        guardTeams(episode, null);
        Instant floor = sql.sql("select episode_activity(?)").param(episode).query(Timestamp.class).single()
                .toInstant();
        Timestamp at = Timestamp.from(BusinessTime.after(clock.instant(), floor));
        var ended = sql.sql("""
                update team_memberships set left_at=?,ended_by=? where department_membership_id=? and left_at is null
                returning id,team_id
                """).params(at, scope.actor(), episode)
                .query((rs, row) -> new AuditRecorder.Fact("TEAM_MEMBERSHIP_ENDED", "TEAM_MEMBERSHIP",
                        rs.getObject("id", UUID.class), null, null,
                        memberDetails(scope, rs.getObject("team_id", UUID.class), episode, current.userId())))
                .list();
        recorder.recordAll(scope.actor(), at.toInstant(), ended);
        var result = sql.sql("update department_memberships set left_at=?,ended_by=? where id=? returning *")
                .params(at, scope.actor(), episode).query(EndedMembershipDTO.class).single();
        recorder.record("DEPARTMENT_MEMBERSHIP_ENDED", "DEPARTMENT_MEMBERSHIP", episode, scope.actor(), null, null,
                result.leftAt(), Map.of("role", result.roleCode(), "userId", result.userId().toString(), "departmentId",
                        scope.department().toString()));
        return result;
    }

    private void membershipEvent(Scope scope, String action, TeamMembership member, Instant at) {
        recorder.record(action, "TEAM_MEMBERSHIP", member.id(), scope.actor(), null, null, at,
                memberDetails(scope, member.teamId(), member.departmentMembershipId(), member.userId()));
    }

    private static Map<String, String> memberDetails(Scope scope, UUID team, UUID episode, UUID user) {
        return Map.of("teamId", team.toString(), "technicianMembershipId", episode.toString(), "departmentId",
                scope.department().toString(), "userId", user.toString());
    }

    /** Detecta equipos con trabajo para los que la baja eliminaría el último destinatario. */
    private void guardTeams(UUID episode, UUID team) {
        if (exists("""
                select 1 from team_memberships m join assignments a on a.team_id=m.team_id and a.ended_at is null
                where m.department_membership_id=? and m.left_at is null and (?::uuid is null or m.team_id=?)
                  and not exists(select 1 from municipal_team_members other where other.team_id=m.team_id
                                 and other.department_membership_id<>m.department_membership_id and other.eligible)
                """, episode, team, team)) {
            throw occupied();
        }
    }

    /** Estabiliza la topología antes de descubrir los titulares y comprobar permisos actuales. */
    private DepartmentAccess start(Scope scope, UUID episode) {
        users.lockAccountAdministration();
        lockAccounts(scope, episode);
        return departmentAccess(scope, true);
    }

    /** PostgreSQL ordena los UUID del actor y el titular antes de tomar ningún bloqueo de catálogo. */
    private void lockAccounts(Scope scope, UUID episode) {
        sql.sql("""
                select id from users where id=? or id=(select user_id from department_memberships where id=?)
                order by id for update
                """).params(scope.actor(), episode).query(UUID.class).list();
    }

    /** Decide por roles actuales y pertenencia en el departamento de la ruta. */
    private DepartmentAccess departmentAccess(Scope scope, boolean write) {
        var user = AccountAccess.account(users, scope.actor(), scope.version(), false);
        boolean admin = user.globalRoles().contains(RoleCode.ADMIN);
        boolean operator = user.globalRoles().contains(RoleCode.OPERATOR);
        boolean coordinator = exists("""
                select 1 from department_memberships m join departments d on d.id=m.department_id
                where user_id=? and d.id=? and d.active and role_code='DEPARTMENT_COORDINATOR' and left_at is null
                """, scope.actor(), scope.department());
        if (!admin && !operator && !coordinator) {
            throw missing();
        }
        return sql.sql("select active, created_at from departments where id=?" + (write ? " for update" : ""))
                .param(scope.department())
                .query((rs, row) -> new DepartmentAccess(admin, coordinator, rs.getBoolean("active"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional().orElseThrow(MunicipalOrganization::missing);
    }

    /** Competencias sobre un departamento visible en la transacción actual. */
    private record DepartmentAccess(boolean admin, boolean coordinator, boolean active, Instant createdAt) {
        /** Comprueba la acción una vez identificados el padre y el recurso de la ruta. */
        void requireWrite(boolean revokeDepartmentRole) {
            if (!admin && (revokeDepartmentRole || !coordinator)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "La cuenta no puede administrar este recurso.");
            }
            if (!revokeDepartmentRole && !active) {
                throw conflict("DEPARTMENT_INACTIVE", "El departamento está inactivo.");
            }
        }
    }

    /** Serializa cambios de catálogo y composición con el equipo de la ruta. */
    private void lockTeam(UUID department, UUID team) {
        sql.sql("select id from teams where department_id=? and id=? for update").params(department, team)
                .query(UUID.class).optional().orElseThrow(MunicipalOrganization::missing);
    }

    /** Obtiene la proyección bajo el padre exacto. */
    private Team findTeam(UUID department, UUID team) {
        return sql.sql("select * from municipal_teams where department_id=? and id=?").params(department, team)
                .query(Team.class).optional().orElseThrow(MunicipalOrganization::missing);
    }

    /** Recupera el episodio bajo ambos padres. */
    private TeamMembership findMember(UUID department, UUID team, UUID member) {
        return sql.sql("select * from municipal_team_members where department_id=? and team_id=? and id=?")
                .params(department, team, member).query(TeamMembership.class).optional()
                .orElseThrow(MunicipalOrganization::missing);
    }

    /** Comprueba una condición de existencia con parámetros enlazados. */
    private boolean exists(String query, Object... args) {
        return sql.sql("select exists(" + query + ")").params(args).query(Boolean.class).single();
    }

    /** Traduce las reglas del catálogo al error semántico de la API. */
    private static CatalogFields fields(String name, String code, String description) {
        try {
            return new CatalogFields(name, code, description);
        } catch (IllegalArgumentException ex) {
            throw invalid(ex.getMessage());
        }
    }

    /** Error indistinguible para ausencias y recursos ocultos. */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORGANIZATION_NOT_FOUND", "Recurso municipal no encontrado.");
    }

    /** Baja ordinaria que requiere redistribuir o retirar trabajo. */
    private static ApiException occupied() {
        return conflict("ACTIVE_ASSIGNMENT", "Hay trabajo activo que requiere este destinatario.");
    }

    /** Conflicto con el estado actual. */
    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    /** Datos incompatibles con la regla de dominio. */
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_ORGANIZATION_DATA", message);
    }
}
