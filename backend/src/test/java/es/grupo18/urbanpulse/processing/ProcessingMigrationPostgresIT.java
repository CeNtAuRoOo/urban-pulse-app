package es.grupo18.urbanpulse.processing;

import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.support.PostgisDePruebas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Instalación consolidada sin Spring: integridad y conservación de datos válidos.
 */
@Testcontainers
class ProcessingMigrationPostgresIT {
    @Container
    final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    /** La FK admite cadenas de archivo, pero rechaza ciclos directos, indirectos y por lote. */
    @Test
    void archivedIncidentsCannotFormCycles() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc = new JdbcTemplate(source);
        var ids = jdbc.queryForList("""
                insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                select uuidv7(),0,0,'PENDING',now(),now() from generate_series(1,3) returning id
                """, UUID.class);
        String merge = "update incidents set merged_into_id=? where id=?";
        jdbc.update(merge, ids.get(1), ids.get(0));
        jdbc.update(merge, ids.get(2), ids.get(1));
        assertThatThrownBy(() -> jdbc.update(merge, ids.get(0), ids.get(2)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(merge, ids.get(2), ids.get(2)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                update incidents set merged_into_id=case when id=? then ?::uuid else ?::uuid end where id in (?,?)
                """, ids.get(1), ids.get(2), ids.get(1), ids.get(1), ids.get(2)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void installsFinalV1AndPreservesReviewsPhotosAndResponseInvariants() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target("1").load().migrate();
        UUID user = UUID.randomUUID(), report = UUID.randomUUID(), legacy = UUID.randomUUID();
        jdbc.update(
                "insert into users(id,display_name,email,password_hash,created_at,updated_at) values(?,'Usuario','migration@example.org',repeat('x',60),now(),now())",
                user);
        UUID parent = UUID.randomUUID();
        jdbc.update(
                "insert into incidents(id,latitude,longitude,status,created_at,updated_at) values(?,0,0,'PENDING',now(),now())",
                parent);
        jdbc.update(
                "insert into reports(id,incident_id,associated_at,reporter_user_id,title,description,latitude,longitude,status,created_at,updated_at,version) values(?,?,now(),?,'Aviso válido','Descripción suficiente',0,0,'REPORTED',now(),now(),0)",
                report, parent, user);
        jdbc.update(
                "insert into report_reviews(id,report_id,reviewed_by_user_id,decision,reason,reviewed_at,resulting_status) values(?,?,?,'VALIDATE',null,now(),'VALIDATED')",
                legacy, report, user);
        jdbc.update(
                "insert into attachments(id,report_id,uploaded_by,original_filename,content_type,storage_key,size_bytes,created_at) values(uuidv7(),?,?,'photo.jpg','IMAGE_JPEG','opaque',42,now())",
                report, user);
        Flyway.configure().dataSource(source).load().migrate();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactly("1");
        assertThat(jdbc.queryForObject("select reason from report_reviews where id=?", String.class, legacy)).isNull();
        assertThat(jdbc.queryForObject("select resulting_status from report_reviews where id=?", String.class, legacy))
                .isEqualTo("VALIDATED");
        assertThat(jdbc.queryForObject("select count(*) from attachments", Integer.class)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                "insert into report_reviews(id,report_id,reviewed_by_user_id,decision,reviewed_at) values(uuidv7(),?,?,'VALIDATE',now())",
                report, user)).isInstanceOf(DataIntegrityViolationException.class);
        UUID request = UUID.randomUUID();
        jdbc.update(
                "insert into report_reviews(id,report_id,reviewed_by_user_id,decision,reason,reviewed_at,resulting_status) values(?,?,?,'REQUEST_INFORMATION','Datos',now(),'AWAITING_INFORMATION')",
                request, report, user);
        jdbc.update("update reports set status='AWAITING_INFORMATION' where id=?", report);
        jdbc.update(
                "insert into report_status_changes(id,report_id,from_status,to_status,changed_at) values(uuidv7(),?,'REPORTED','AWAITING_INFORMATION',now())",
                report);
        String response = "insert into report_information_responses(id,report_id,review_id,responded_by_user_id,message,responded_at) values(uuidv7(),?,?,?,?,now())";
        assertThatThrownBy(() -> jdbc.update(response, report, legacy, user, "Mensaje"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(response, UUID.randomUUID(), request, user, "Mensaje"))
                .isInstanceOf(DataIntegrityViolationException.class);
        UUID other = UUID.randomUUID();
        jdbc.update(
                "insert into reports(id,incident_id,associated_at,reporter_user_id,title,description,latitude,longitude,status,created_at,updated_at,version) values(?,?,now(),?,'Otro aviso','Descripción suficiente',0,0,'REPORTED',now(),now(),0)",
                other, parent, user);
        assertThatThrownBy(() -> jdbc.update(response, other, request, user, "Mensaje"))
                .isInstanceOf(DataIntegrityViolationException.class);
        for (String message : new String[] { null, "ab", " ", " texto", "texto\t", "\u2003".repeat(3),
                "🚦".repeat(2001) }) {
            assertThatThrownBy(() -> jdbc.update(response, report, request, user, message))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.update(response, report, request, user, "🚦".repeat(2000))).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(response, report, request, user, "Segunda respuesta"))
                .isInstanceOf(DataIntegrityViolationException.class);
        Flyway.configure().dataSource(source).load().validate();
    }

    /**
     * Sustituye el ensayo histórico V1/V5/V2; V1 actual no actualiza bases anteriores.
     */
    @Test
    void reinstallIsIdempotentAndAllConstraintsAreValidated() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_schema='public' and table_type='BASE TABLE' and table_name not in ('flyway_schema_history','spatial_ref_sys')",
                Integer.class)).isEqualTo(18);
        assertThat(jdbc.queryForObject(
                "select count(*) from pg_constraint where connamespace='public'::regnamespace and not convalidated",
                Integer.class)).isZero();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success", String.class))
                .containsExactly("1");
        assertThat(jdbc.queryForList(
                "select proname from pg_proc where pronamespace='public'::regnamespace and proname like 'map_%'",
                String.class)).containsExactlyInAnyOrder("map_xy_v1", "map_lat_v1", "map_lon_v1", "map_outline_v1",
                        "map_vertices_v1", "map_in_malaga_v1", "map_public_point_v1");
        assertThat(jdbc.queryForList(
                "select indexname from pg_indexes where schemaname='public' and indexname like 'maps_%'", String.class))
                        .containsExactlyInAnyOrder("maps_exact_location_idx", "maps_public_location_idx");
        assertThat(jdbc.queryForList("select code from roles", String.class)).containsExactlyInAnyOrder("CITIZEN",
                "OPERATOR", "ADMIN", "DEPARTMENT_COORDINATOR", "TECHNICIAN");
        for (String table : java.util.List.of("users", "departments", "categories", "reports", "incidents"))
            assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class)).isZero();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
    }
}
