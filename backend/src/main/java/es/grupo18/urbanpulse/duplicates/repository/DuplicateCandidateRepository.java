package es.grupo18.urbanpulse.duplicates.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.duplicates.dto.DuplicateCandidateDTO;

/**
 * Puntúa y ordena en PostgreSQL antes de limitar a veinte. El prefiltro geográfico de 251 m absorbe diferencias entre
 * los radios esféricos. Solo es elegible la distancia Haversine de hasta 250 m calculada con el radio contractual de
 * 6.371.000 m.
 */
@Repository
public class DuplicateCandidateRepository {

    private final JdbcTemplate jdbc;

    /**
     * Configura el plazo JDBC exclusivamente para el ranking.
     *
     * @param source conexiones al catálogo PostgreSQL/PostGIS
     */
    public DuplicateCandidateRepository(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    /**
     * Selecciona la mejor pareja de observaciones de cada destino dentro del radio Haversine.
     *
     * @param reportId origen ya autorizado
     * @return destinos ordenados con el recuento real de reportes no rechazados
     */
    public List<DuplicateCandidateDTO> find(UUID reportId) {
        return jdbc.query(
                """
                        with origin as (
                            select r.id,r.incident_id,r.latitude,r.longitude,r.created_at,i.category_id
                            from reports r join incidents i on i.id=r.incident_id where r.id=?
                        ), sources as (
                            select latitude,longitude,created_at,incident_id,category_id from origin
                            union select i.latitude,i.longitude,i.created_at,i.id,i.category_id from origin o join incidents i on i.id=o.incident_id
                        ), pairs as (
                            select d.*,s.category_id as source_category,
                                abs(extract(epoch from d.observed_at-s.created_at))/3600.0 as hours,
                                least(1.0,greatest(0.0,power(sin(radians(d.lat-s.latitude)/2),2)
                                    +cos(radians(s.latitude))*cos(radians(d.lat))*power(sin(radians(d.lon-s.longitude)/2),2))) as a
                            from sources s cross join lateral (
                                select i.id,i.id as obs,i.category_id,i.latitude as lat,i.longitude as lon,i.created_at as observed_at
                                from incidents i where i.id<>s.incident_id and i.merged_into_id is null and i.status not in ('RESOLVED','CLOSED')
                                  and ST_DWithin(ST_SetSRID(ST_MakePoint(i.longitude,i.latitude),4326)::geography,
                                      ST_SetSRID(ST_MakePoint(s.longitude,s.latitude),4326)::geography,251,false)
                                union all
                                select i.id,r.id,i.category_id,r.latitude,r.longitude,r.created_at from reports r join incidents i on i.id=r.incident_id
                                where r.status<>'REJECTED' and i.id<>s.incident_id and i.merged_into_id is null and i.status not in ('RESOLVED','CLOSED')
                                  and ST_DWithin(ST_SetSRID(ST_MakePoint(r.longitude,r.latitude),4326)::geography,
                                      ST_SetSRID(ST_MakePoint(s.longitude,s.latitude),4326)::geography,251,false)
                            ) d
                        ), eligible as materialized (
                            select p.*,m.distance from pairs p cross join lateral
                            (select 12742000.0*atan2(sqrt(a),sqrt(1-a)) as distance) m where m.distance<=250
                        ), support as (
                            select k.id,count(r.id) as n from (select distinct id from eligible) k left join reports r
                              on r.incident_id=k.id and r.status<>'REJECTED' group by k.id
                        ), ranked as (
                            select e.*,n,category_id=source_category as same,
                              (case when category_id is null or source_category is null then .60 else .54 end)*(1-distance/250)
                              +(case when category_id is null or source_category is null then .30 else .27 end)*greatest(0,1-hours/72)
                              +(case when category_id=source_category then .09 else 0 end)+.10*least(n/10.0,1) as score
                            from eligible e join support using(id)
                        ), best as (
                            select distinct on(id) * from ranked order by id,score desc,distance,hours,obs
                        ) select * from best order by score desc,id limit 20
                        """,
                (rs, n) -> new DuplicateCandidateDTO(rs.getObject("id", UUID.class), rs.getDouble("score"),
                        rs.getDouble("distance"), rs.getDouble("hours"), rs.getLong("n"),
                        reasons(rs.getDouble("hours"), rs.getBoolean("same"), rs.getLong("n"))),
                reportId);
    }

    /**
     * Razones públicas correspondientes a la misma pareja que determinó la puntuación.
     *
     * @param hours diferencia temporal absoluta en horas
     * @param same  coincidencia de categorías conocidas
     * @param count número de reportes no rechazados
     * @return factores presentes en la puntuación
     */
    private static List<String> reasons(double hours, boolean same, long count) {
        List<String> reasons = new ArrayList<>();
        reasons.add("NEARBY_LOCATION");
        if (hours < 72)
            reasons.add("CLOSE_IN_TIME");
        if (same)
            reasons.add("SAME_CATEGORY");
        if (count > 0)
            reasons.add("REPORT_SUPPORT");
        return List.copyOf(reasons);
    }
}
