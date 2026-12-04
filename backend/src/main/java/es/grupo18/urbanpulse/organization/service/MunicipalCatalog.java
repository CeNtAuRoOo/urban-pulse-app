package es.grupo18.urbanpulse.organization.service;

import java.util.ArrayList;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.organization.dto.MunicipalPage;
import es.grupo18.urbanpulse.organization.dto.TechnicianDTO;
import es.grupo18.urbanpulse.organization.model.Team;
import es.grupo18.urbanpulse.organization.model.TeamMembership;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;

/** Proyecciones del catálogo sin datos de contacto. Los filtros se aplican antes del total y del límite. */
@Repository
class MunicipalCatalog {
    private final JdbcClient sql;

    /** @param sql conexión de la transacción del servicio */
    MunicipalCatalog(JdbcClient sql) {
        this.sql = sql;
    }

    /**
     * Filtros de vigencia y disponibilidad independientes.
     *
     * @param page     página desde uno
     * @param pageSize tamaño de página
     * @param active   vigencia del episodio o del equipo
     * @param eligible disponibilidad actual
     */
    record Filter(int page, int pageSize, Boolean active, Boolean eligible) {
        Filter {
            PageMetadata.validate(page, pageSize);
        }
    }

    /** Página de equipos del departamento. */
    MunicipalPage<Team> teams(UUID department, Filter filter) {
        return page("municipal_teams", department, null, filter, "lower(name), id", Team.class);
    }

    /** Página de adscripciones históricas de un único equipo. */
    MunicipalPage<TeamMembership> members(UUID department, UUID team, Filter filter) {
        return page("municipal_team_members", department, team, filter, "joined_at, id", TeamMembership.class);
    }

    /** Página de episodios técnicos del departamento. */
    MunicipalPage<TechnicianDTO> technicians(UUID department, Filter filter) {
        return page("municipal_technicians", department, null, filter, "lower(display_name), id", TechnicianDTO.class);
    }

    /** Compone solo con identificadores SQL internos. Los argumentos HTTP viajan como parámetros. */
    private <T> MunicipalPage<T> page(String view, UUID department, UUID team, Filter filter, String order,
            Class<T> type) {
        String from = " from " + view + " where department_id=?";
        var values = new ArrayList<Object>();
        values.add(department);
        if (team != null) {
            from += " and team_id=?";
            values.add(team);
        }
        if (filter.active() != null) {
            from += " and active=?";
            values.add(filter.active());
        }
        if (filter.eligible() != null) {
            from += " and eligible=?";
            values.add(filter.eligible());
        }
        long total = sql.sql("select count(*)" + from).params(values).query(Long.class).single();
        values.add(filter.pageSize());
        values.add((filter.page() - 1) * filter.pageSize());
        var items = sql.sql("select *" + from + " order by " + order + " limit ? offset ?").params(values).query(type)
                .list();
        return new MunicipalPage<>(items, new PageMetadata(filter.page(), filter.pageSize(), total,
                (int) Math.ceilDiv(total, filter.pageSize())));
    }
}
