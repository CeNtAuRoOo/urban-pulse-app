package es.grupo18.urbanpulse.incidents.repository;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.incidents.service.IncidentVisibility.Access;
import es.grupo18.urbanpulse.incidents.service.OperationalFilters;

/** Pagina la unión de ámbitos del panel antes de materializar los detalles. */
@Repository
@RequiredArgsConstructor
public class OperationalRepository {

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Ordena primero por prioridad si se solicita y desempata por fecha de alta e identificador.
     *
     * @param access  facultades vigentes
     * @param filters selección validada
     * @param page    posición y tamaño validados
     * @param sort    orden de prioridad opcional
     * @return identificadores y total de la misma instantánea
     */
    public Page<UUID> directory(Access access, OperationalFilters filters, PageRequest page, String sort) {
        var args = new MapSqlParameterSource();
        String selection = " from incidents i where " + OperationalSelection.where(access, filters, args);
        String priority = sort == null ? "" : "array_position(array['LOW','MEDIUM','HIGH','CRITICAL'],"
                + "cast(i.priority as text)) " + ("priority,asc".equals(sort) ? "asc" : "desc") + " nulls last, ";
        long total = jdbc.queryForObject("select count(*)" + selection, args, Long.class);
        var ids = jdbc.queryForList("select i.id" + selection + " order by " + priority
                + "i.created_at desc,i.id desc limit :size offset :offset",
                args.addValue("size", page.getPageSize()).addValue("offset", page.getOffset()), UUID.class);
        return new PageImpl<>(ids, page, total);
    }
}
