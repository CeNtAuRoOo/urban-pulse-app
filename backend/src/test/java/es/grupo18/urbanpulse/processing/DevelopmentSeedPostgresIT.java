package es.grupo18.urbanpulse.processing;

import java.nio.file.Path;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import es.grupo18.urbanpulse.support.PostgisDePruebas;

import static org.assertj.core.api.Assertions.assertThat;

/** Instala las migraciones y ejecuta dos veces el seed completo exclusivamente en el PostgreSQL del test. */
@Testcontainers
class DevelopmentSeedPostgresIT {
    @Container
    final PostgreSQLContainer postgres = PostgisDePruebas.nuevo().withDatabaseName("urban-pulse")
            .withUsername("urbanpulse");

    /** Verifica la segunda carga y la correspondencia entre expediente, ejecución e historia. */
    @Test
    void realSeedCommitsOnceWithIndependentIdsAndDomainHistory() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load()
                .migrate();
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("dev/database/seed.sql").toAbsolutePath()),
                "/tmp/dev-seed.sql");
        String first = null;
        for (int pass = 0; pass < 2; pass++) {
            var result = postgres.execInContainer("env", "PGOPTIONS=-c urbanpulse.environment=compose-dev", "psql",
                    "-X", "-U", "urbanpulse", "-d", "urban-pulse", "-f", "/tmp/dev-seed.sql");
            assertThat(result.getExitCode()).as(result.getStderr()).isZero();
            var snapshot = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c", """
                    select count(*), encode(sha256(convert_to(string_agg(
                        jsonb_build_array(id,schema_version,occurred_at,payload,state)::text,chr(10) order by id),
                        'UTF8')),'hex'), (select loaded_at from dev_seed_completed)
                    from audit_outbox
                    """);
            assertThat(snapshot.getExitCode()).as(snapshot.getStderr()).isZero();
            if (pass == 0) first = snapshot.getStdout();
            else assertThat(snapshot.getStdout()).isEqualTo(first);
        }
        var outbox = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c", """
                select count(*) filter(where payload::jsonb->>'action'='REPORT_CREATED'),
                       count(*) filter(where payload::jsonb->>'action'='REPORT_REASSOCIATED'),
                       count(*) filter(where payload::jsonb->>'action'='WORK_ASSIGNED'),
                       count(*) filter(where id::text<>payload::jsonb->>'id' or state<>'PENDING'),
                       (select count(*) from user_roles where role_code='AUDITOR') from audit_outbox
                """);
        assertThat(outbox.getStdout().trim()).isEqualTo("10000|1|9|0|1");
        // La carga masiva usa SQL: comprobar el cuerpo real con las mismas reglas que usa el consumidor.
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory();
                var connection = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                        postgres.getPassword());
                var query = connection.createStatement();
                var rows = query.executeQuery("select id,payload,occurred_at from audit_outbox")) {
            var contract = new es.grupo18.urbanpulse.audit.messaging.EventContract(factory.getValidator());
            while (rows.next()) {
                var event = contract.decode(rows.getBytes("payload"));
                assertThat(event.id()).isEqualTo(rows.getObject("id"));
                assertThat(event.occurredAt()).isEqualTo(rows.getTimestamp("occurred_at").toInstant());
            }
        }
        var counts = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c",
                "select count(*),count(distinct incident_id),count(*) filter(where id=incident_id) from reports");
        assertThat(counts.getStdout().trim()).isEqualTo("10000|9999|0");
        var work = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c", """
                select count(*), count(*) filter (where ended_at is null),
                    count(*) filter (where ended_at is null and accepted_at is not null),
                    count(*) filter (where outcome='WITHDRAWN'), count(*) filter (where outcome='REASSIGNED'),
                    count(*) filter (where outcome='RESOLVED'),
                    (select count(*) from active_work_technicians),
                    (select count(*) from incidents i where (status in ('IN_PROGRESS','WORK_ASSIGNED')) <>
                        exists(select from assignments a where a.incident_id=i.id and ended_at is null)),
                    (select count(*) from incidents where status='CLOSED'),
                    (select count(*) from incident_status_changes
                        where from_status='RESOLVED' and to_status='ASSIGNED_TO_DEPARTMENT')
                from assignments
                """);
        var chronology = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c", """
                select count(*) from (
                select from department_memberships m join users u on u.id=m.user_id
                    join departments d on d.id=m.department_id
                    where greatest(d.created_at,d.updated_at,u.created_at,u.updated_at)>=m.joined_at
                union all select from teams t join departments d on d.id=t.department_id
                    where greatest(d.created_at,d.updated_at)>=t.created_at
                union all select from department_referrals r join departments d on d.id=r.to_department_id
                    where greatest(d.created_at,d.updated_at)>=r.referred_at
                union all select from assignments a
                where a.accepted_at<=a.assigned_at or a.ended_at<=greatest(a.assigned_at,a.accepted_at)
                or not exists (
                    select from department_memberships d
                    where d.id=a.department_membership_id and d.joined_at<a.assigned_at
                        and (d.left_at is null or d.left_at>a.ended_at)
                    union all
                    select from team_memberships m join department_memberships d on d.id=m.department_membership_id
                    join teams t on t.id=m.team_id where m.team_id=a.team_id
                        and greatest(t.created_at,m.joined_at,d.joined_at)<a.assigned_at
                        and (a.accepted_by is null or d.user_id=a.accepted_by)
                        and (m.left_at is null or m.left_at>a.accepted_at))) anomalies
                """);
        assertThat(chronology.getExitCode()).as(chronology.getStderr()).isZero();
        assertThat(chronology.getStdout().trim()).isEqualTo("0");
        assertThat(work.getExitCode()).as(work.getStderr()).isZero();
        assertThat(work.getStdout().trim()).isEqualTo("9|4|2|1|1|3|4|0|1|1");
    }
}
