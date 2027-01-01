package es.grupo18.urbanpulse.maps.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.incidents.service.IncidentVisibility.Access;
import es.grupo18.urbanpulse.maps.service.MapQuery;
import es.grupo18.urbanpulse.maps.service.MapQueryService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Experimento optativo sobre la misma distribución del Testcontainer, sin umbrales de CI. */
public record MapExperiment(JdbcTemplate jdbc, PlatformTransactionManager transactions, JsonMapper json,
        MapQueryService maps) {
    private static final String EXPLAIN = "explain (analyze, buffers, wal, timing off, format json) ";
    private static final String CREATE = """
            create index if not exists maps_public_location_idx on incidents
            using gist (map_public_point_v1(latitude, longitude)) where map_in_malaga_v1(latitude, longitude)
            """;
    private static final String DROP = "drop index if exists maps_public_location_idx";

    /** Guarda tiempos individuales, planes de las consultas reales y coste de modificar cien ubicaciones. */
    public void compare(PostgreSQLContainer container, String name, MapQuery query, UUID reader, UUID operator,
            int samples) throws IOException {
        assertThat(samples).isGreaterThanOrEqualTo(100);
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL().split("[?]")[0])
                    .isEqualTo(container.getJdbcUrl().split("[?]")[0]);
        } catch (java.sql.SQLException ex) {
            throw new IllegalStateException(ex);
        }
        var ddl = new JdbcTemplate(
                new DriverManagerDataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword()));
        var dir = Files.createDirectories(Path.of("target", "map-experiment"));
        var original = bytes() > 0;
        var results = new LinkedHashMap<String, byte[]>();
        var baseline = new LinkedHashMap<String, Series>();
        try {
            for (var indexed : List.of(original, !original)) {
                ddl.execute(indexed ? CREATE : DROP);
                var run = new LinkedHashMap<String, Object>();
                run.put("indexBytes", bytes());
                var start = scans();
                for (var access : List.of(new Access(reader, false), new Access(operator, true))) {
                    var mode = access.global() ? "exact" : "public";
                    var reference = json.writeValueAsBytes(maps.find(access.actor(), 0, query));
                    assertThat(results.computeIfAbsent(mode, key -> reference)).isEqualTo(reference);
                    var series = measure(query, access, samples, reference);
                    var selection = MapIncidentRepository.selection(query, access);
                    var plan = new NamedParameterJdbcTemplate(jdbc).queryForObject(EXPLAIN + selection.sql(),
                            selection.args(), String.class);
                    run.put(mode, series);
                    run.put(mode + "Plan", json.readTree(plan));
                    var previous = baseline.putIfAbsent(mode, series);
                    System.out.printf("MAP_RUN %s indexed=%s %s p95=%dus p99=%dus alert=%s%n", name, indexed, mode,
                            series.p95(), series.p99(), previous != null && series.slowerThan(previous));
                }
                run.put("publicScans", scans() - start);
                new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    status.setRollbackOnly();
                    run.put("insert", writePlan(
                            """
                                    insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                                    select uuidv7(),latitude,longitude,'PENDING',now(),now() from map_cases order by id limit 100
                                    """));
                    run.put("update", writePlan("""
                            update incidents set longitude=longitude+0.000001
                            where id in (select id from map_cases order by id limit 100)
                            """));
                });
                Files.write(dir.resolve(name + (indexed ? "-with" : "-without") + ".json"),
                        json.writerWithDefaultPrettyPrinter().writeValueAsBytes(run));
            }
        } finally {
            ddl.execute(original ? CREATE : DROP);
        }
    }

    private long bytes() {
        return jdbc.queryForObject("select coalesce(pg_relation_size(to_regclass('maps_public_location_idx')),0)",
                Long.class);
    }

    private long scans() {
        jdbc.execute("select pg_stat_force_next_flush()");
        return jdbc.queryForObject("select coalesce(sum(idx_scan),0) from pg_stat_user_indexes "
                + "where indexrelname='maps_public_location_idx'", Long.class);
    }

    private JsonNode writePlan(String sql) {
        return json.readTree(jdbc.queryForObject(EXPLAIN + sql, String.class));
    }

    private Series measure(MapQuery query, Access access, int samples, byte[] reference) {
        var times = new long[samples];
        for (int i = -5; i < samples; i++) {
            long start = System.nanoTime();
            var response = maps.find(access.actor(), 0, query);
            long micros = (System.nanoTime() - start) / 1_000;
            assertThat(json.writeValueAsBytes(response)).isEqualTo(reference);
            if (i >= 0)
                times[i] = micros;
        }
        return Series.of(times);
    }

    record Series(long[] micros, long p95, long p99) {
        static Series of(long[] samples) {
            var sorted = Arrays.stream(samples).sorted().toArray();
            return new Series(samples, sorted[(int) Math.ceil(samples.length * .95) - 1],
                    sorted[(int) Math.ceil(samples.length * .99) - 1]);
        }

        // Una alerta orienta la repetición del ensayo. No constituye por sí sola una regresión.
        boolean slowerThan(Series previous) {
            return p95 > 1.25 * previous.p95 || p99 > 1.25 * previous.p99;
        }
    }
}
