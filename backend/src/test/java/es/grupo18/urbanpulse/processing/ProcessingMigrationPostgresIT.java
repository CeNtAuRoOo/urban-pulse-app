package es.grupo18.urbanpulse.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.support.PostgisDePruebas;

/**
 * Comprueba la instalación del esquema y sus restricciones sin iniciar Spring.
 */
@Testcontainers
class ProcessingMigrationPostgresIT {
    @Container
    final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @Test
    void outboxPreservesLiveLeaseAndRequiresRfcUuidAndPairedLease() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).load().migrate();
        var db = new JdbcTemplate(source);
        db.update("""
                INSERT INTO audit_outbox(id,schema_version,payload,occurred_at,state,lease_token,lease_until)
                VALUES (uuidv7(),2,'{"original":true}',now(),'IN_FLIGHT',uuidv7(),now()+interval '10 minutes')
                """);
        assertThat(db.queryForObject("SELECT to_regclass('public.audit_events') IS NULL", Boolean.class)).isTrue();
        var before = db.queryForMap("SELECT * FROM audit_outbox");
        Flyway.configure().dataSource(source).load().migrate();
        assertThat(db.queryForMap("SELECT * FROM audit_outbox")).isEqualTo(before);
        for (UUID bad : java.util.List.of(new UUID(0, 0), new UUID(0x7000, 9), UUID.randomUUID())) {
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO audit_outbox(id,schema_version,payload,occurred_at) VALUES (?,2,'{}',now())
                    """, bad)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("audit_outbox_uuidv7");
        }
        for (String state : java.util.List.of("IN_FLIGHT", "PENDING", "PUBLISHED")) {
            for (int mask = 0; mask < 8; mask++) {
                boolean token = (mask & 1) != 0, until = (mask & 2) != 0, published = (mask & 4) != 0;
                Runnable insert = () -> db.update("""
                        INSERT INTO audit_outbox(id,schema_version,payload,occurred_at,state,lease_token,lease_until,published_at)
                        VALUES (uuidv7(),2,'{}',now(),?,CASE WHEN ? THEN uuidv7() END,
                                CASE WHEN ? THEN now() END,CASE WHEN ? THEN now() END)
                        """, state, token, until, published);
                if (token == until && token == state.equals("IN_FLIGHT") && published == state.equals("PUBLISHED")) {
                    insert.run();
                } else {
                    assertThatThrownBy(insert::run).isInstanceOf(DataIntegrityViolationException.class);
                }
            }
        }
        assertThat(db.queryForObject("SELECT count(*) FROM audit_outbox", Integer.class)).isEqualTo(4);
    }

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
    void rerunningFlywayPreservesReviewsPhotosAndResponseInvariants() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        var flyway = Flyway.configure().dataSource(source).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(PostgisDePruebas.MIGRACIONES.size());
        UUID user = UUID.randomUUID(), report = UUID.randomUUID(), initialReview = UUID.randomUUID();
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
                initialReview, report, user);
        jdbc.update(
                "insert into attachments(id,report_id,uploaded_by,original_filename,content_type,storage_key,size_bytes,created_at) values(uuidv7(),?,?,'photo.jpg','IMAGE_JPEG','opaque',42,now())",
                report, user);
        UUID department = jdbc.queryForObject("insert into departments(name,code) values('Unidad','UN') returning id",
                UUID.class);
        UUID category = jdbc.queryForObject("insert into categories(name) values('Alumbrado') returning id",
                UUID.class);
        jdbc.update(
                "update incidents set status='ASSIGNED_TO_DEPARTMENT',category_id=?,assigned_department_id=?,priority='HIGH' where id=?",
                category, department, parent);
        jdbc.update("update reports set status='VALIDATED',updated_at=now(),version=1 where id=?", report);
        UUID referral = jdbc.queryForObject(
                """
                        insert into department_referrals(incident_id,to_department_id,referred_by_user_id,category_id,reason,referred_at)
                        values(?,?,?,?,'Competencia de alumbrado',now()) returning id
                        """,
                UUID.class, parent, department, user, category);
        var referralBefore = jdbc.queryForMap("select * from department_referrals where id=?", referral);
        var incidentBefore = jdbc.queryForMap("select * from incidents where id=?", parent);
        var reportBefore = jdbc.queryForMap("select * from reports where id=?", report);
        var mapBefore = jdbc.queryForObject("select map_in_malaga_v1(36.7213,-4.4214)", Boolean.class);
        UUID transition = jdbc.queryForObject("""
                insert into incident_status_changes(incident_id,changed_by_user_id,from_status,to_status,changed_at)
                values(?,?,'PENDING','ASSIGNED_TO_DEPARTMENT',now()) returning id
                """, UUID.class, parent, user);
        UUID comment = jdbc.queryForObject("""
                insert into incident_comments(incident_id,author_id,visibility,body,created_at)
                values(?,?,'PUBLIC','Derivado a alumbrado',now()) returning id
                """, UUID.class, parent, user);
        var notice = jdbc.queryForMap("select * from incident_comments where id=?", comment);
        var before = jdbc.queryForMap(
                "select incident_id,changed_by_user_id,from_status,to_status,changed_at from incident_status_changes where id=?",
                transition);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForMap("select * from incident_comments where id=?", comment)).isEqualTo(notice);
        assertThat(jdbc.queryForMap("select * from department_referrals where id=?", referral))
                .isEqualTo(referralBefore);
        assertThat(jdbc.queryForMap("select * from incidents where id=?", parent)).isEqualTo(incidentBefore);
        assertThat(jdbc.queryForMap("select * from reports where id=?", report)).isEqualTo(reportBefore);
        assertThat(jdbc.queryForObject("select map_in_malaga_v1(36.7213,-4.4214)", Boolean.class)).isEqualTo(mapBefore);
        assertThat(jdbc.queryForMap(
                "select incident_id,changed_by_user_id,from_status,to_status,changed_at from incident_status_changes where id=?",
                transition)).isEqualTo(before);
        assertThat(jdbc.queryForObject(
                "select assignment_id is null and reason is null and resolution_notes is null from incident_status_changes where id=?",
                Boolean.class, transition)).isTrue();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
        assertThat(jdbc.queryForObject("select reason from report_reviews where id=?", String.class, initialReview)).isNull();
        assertThat(jdbc.queryForObject("select resulting_status from report_reviews where id=?", String.class, initialReview))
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
        assertThatThrownBy(() -> jdbc.update(response, report, initialReview, user, "Mensaje"))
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
        flyway.validate();
    }

    /**
     * Comprueba que Flyway instala el esquema completo desde cero.
     */
    @Test
    void reinstallIsIdempotentAndAllConstraintsAreValidated() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(PostgisDePruebas.MIGRACIONES.size());
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_schema='public' and table_type='BASE TABLE' and table_name not in ('flyway_schema_history','spatial_ref_sys')",
                Integer.class)).isEqualTo(23);
        assertThat(jdbc.queryForObject(
                "select to_regnamespace('cartografia') is null and to_regnamespace('urban_context') is null",
                Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject(
                "select extnamespace='public'::regnamespace from pg_extension where extname='postgis'",
                Boolean.class)).isTrue();
        assertThat(jdbc.queryForList("""
                select indexname from pg_indexes where schemaname='public' and indexdef like '% USING gist %'
                and tablename in ('reports', 'incidents') and indexname like 'duplicate_%'
                """, String.class)).containsExactlyInAnyOrder("duplicate_report_positions", "duplicate_incident_positions");
        assertThat(jdbc.queryForObject(
                "select count(*) from pg_constraint where connamespace='public'::regnamespace and not convalidated",
                Integer.class)).isZero();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
        assertThat(jdbc.queryForList(
                "select proname from pg_proc where pronamespace='public'::regnamespace and proname like 'map_%'",
                String.class)).containsExactlyInAnyOrder("map_xy_v1", "map_lat_v1", "map_lon_v1", "map_outline_v1",
                        "map_vertices_v1", "map_in_malaga_v1", "map_public_point_v1");
        assertThat(jdbc.queryForList(
                "select indexname from pg_indexes where schemaname='public' and indexname like 'maps_%'", String.class))
                        .containsExactly("maps_exact_location_idx");
        assertThat(jdbc.queryForList("select code from roles", String.class)).containsExactlyInAnyOrder("CITIZEN", "AUDITOR",
                "OPERATOR", "ADMIN", "DEPARTMENT_COORDINATOR", "TECHNICIAN");
        for (String table : java.util.List.of("users", "departments", "categories", "reports", "incidents"))
            assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class)).isZero();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
    }

    /** La matriz, el trabajo del mismo expediente y las fechas se comprueban también al escribir SQL directo. */
    @Test
    void migrationRejectsInvalidWorkFactsAndChronology() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID user = jdbc.queryForObject("""
                insert into users(id,display_name,email,password_hash,created_at,updated_at)
                values(uuidv7(),'Persona','work@example.test',repeat('x',60),now(),now()) returning id
                """, UUID.class);
        UUID unit = jdbc.queryForObject("insert into departments(name,code) values('Obras','OB') returning id",
                UUID.class);
        UUID category = jdbc.queryForObject("insert into categories(name) values('Vía pública') returning id",
                UUID.class);
        UUID team = jdbc.queryForObject("""
                insert into teams(department_id,name,code,active,created_at,updated_at)
                values(?,'Turno A','TA',true,now(),now()) returning id
                """, UUID.class, unit);
        var parents = jdbc.queryForList(
                """
                        insert into incidents(id,latitude,longitude,assigned_department_id,category_id,priority,status,created_at,updated_at)
                        select uuidv7(),0,0,?,?,'HIGH','ASSIGNED_TO_DEPARTMENT',now(),now() from generate_series(1,2) returning id
                        """,
                UUID.class, unit, category);
        UUID work = jdbc.queryForObject("""
                insert into assignments(incident_id,department_id,team_id,assigned_by,reason,assigned_at)
                values(?,?,?,?,'Reparación',now()) returning id
                """, UUID.class, parents.getFirst(), unit, team, user);
        for (String change : java.util.List.of("accepted_at=now()", "ended_at=now()", "reason='ab'",
                "end_reason='Motivo sin fin'", "outcome='RESOLVED'", "reason=repeat('🚦',1001)")) {
            assertThatThrownBy(() -> jdbc.update("update assignments set " + change + " where id=?", work))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        String transition = """
                insert into incident_status_changes(incident_id,assignment_id,changed_by_user_id,from_status,to_status,changed_at,reason,resolution_notes)
                values(?,?,?, ?,?,now(),?,?)
                """;
        assertThat(jdbc.update(transition, parents.getFirst(), work, user, "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED",
                "Reparación", null)).isOne();
        assertThatThrownBy(() -> jdbc.update(transition, parents.getLast(), work, user, "WORK_ASSIGNED", "IN_PROGRESS",
                null, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(transition, parents.getFirst(), work, user, "WORK_ASSIGNED",
                "WORK_ASSIGNED", null, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                () -> jdbc.update(transition, parents.getFirst(), work, user, "IN_PROGRESS", "RESOLVED", null, null))
                        .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                () -> jdbc.update(transition, parents.getFirst(), null, user, "RESOLVED", "CLOSED", null, null))
                        .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update incidents set status='RESOLVED' where id=?", parents.getFirst()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                () -> jdbc.update("update incidents set resolved_at=created_at where id=?", parents.getFirst()))
                        .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "update assignments set accepted_at=assigned_at-interval '1 second',accepted_by=? where id=?", user,
                work)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
