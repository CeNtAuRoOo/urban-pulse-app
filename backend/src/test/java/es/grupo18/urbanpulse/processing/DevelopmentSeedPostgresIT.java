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

/** Instala V1 y ejecuta dos veces el seed completo exclusivamente en el PostgreSQL del test. */
@Testcontainers
class DevelopmentSeedPostgresIT {
    @Container
    final PostgreSQLContainer postgres = PostgisDePruebas.nuevo().withDatabaseName("urban-pulse")
            .withUsername("urbanpulse");

    @Test
    void realSeedCommitsOnceWithIndependentIdsAndDomainHistory() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load()
                .migrate();
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("dev/database/seed.sql").toAbsolutePath()),
                "/tmp/dev-seed.sql");
        for (int pass = 0; pass < 2; pass++) {
            var result = postgres.execInContainer("env", "PGOPTIONS=-c urbanpulse.environment=compose-dev", "psql",
                    "-X", "-U", "urbanpulse", "-d", "urban-pulse", "-f", "/tmp/dev-seed.sql");
            assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        }
        var counts = postgres.execInContainer("psql", "-XAt", "-U", "urbanpulse", "-d", "urban-pulse", "-c",
                "select count(*),count(distinct incident_id),count(*) filter(where id=incident_id) from reports");
        assertThat(counts.getStdout().trim()).isEqualTo("10000|9999|0");
    }
}
