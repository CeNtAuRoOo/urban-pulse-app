package es.grupo18.urbanpulse.urbancontext.integration;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration tests against a real PostGIS (Testcontainers).
 *
 * Tables used by the current JPA model (see DD-005 §7.3 and V1__create_tables.sql):
 *   - urban_context.datasets
 *   - urban_context.contexto_urbano   (Feature entity)
 *   - urban_context.observations      (AEMET weather)
 *
 * The legacy `urban_context.features` table from the old design is no
 * longer part of the schema and must NOT be referenced here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext
@ActiveProfiles("test")
class UrbanContextIntegrationTest {

    private static final DockerImageName POSTGIS_IMAGE =
            DockerImageName.parse("postgis/postgis:16-3.4")
                    .asCompatibleSubstituteFor("postgres");

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(POSTGIS_IMAGE)
                    .withDatabaseName("urban_context_test")
                    .withUsername("test")
                    .withPassword("test");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void overrideDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    org.springframework.core.env.Environment env;

    @BeforeEach
    void limpiarDatabase() {
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS urban_context");
        // Truncate all three real tables. Order: leaves first, then datasets
        // last (in case an explicit FK ordering is needed; CASCADE handles it
        // anyway, but being explicit avoids surprises if the schema evolves).
        jdbc.execute("TRUNCATE TABLE urban_context.observations RESTART IDENTITY CASCADE");
        jdbc.execute("TRUNCATE TABLE urban_context.contexto_urbano RESTART IDENTITY CASCADE");
        jdbc.execute("TRUNCATE TABLE urban_context.datasets RESTART IDENTITY CASCADE");
    }

    @Test
    void contextLoads() {
        Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
        assertThat(one).isEqualTo(1);
    }

    @Test
    void persisteYLeeDataset() {
        jdbc.update("""
                INSERT INTO urban_context.datasets
                    (dataset_id, name, source_type, data_type, is_active, version)
                VALUES (?, ?, ?, ?, ?, ?)
                """, "malaga-2024-q4", "Datasets urbanos Málaga 2024 Q4",
                "MALAGA_OPEN_DATA", "JSON", true, "2024-Q4");

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT dataset_id, name, is_active FROM urban_context.datasets");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("dataset_id", "malaga-2024-q4")
                .containsEntry("name", "Datasets urbanos Málaga 2024 Q4");
    }

    @Test
    void persisteYLeeFeature() {
        // Optional: seed a dataset for realism. contexto_urbano has no FK to
        // datasets, but this mirrors how the ingestion pairs datasets and features.
        jdbc.update("""
                INSERT INTO urban_context.datasets
                    (dataset_id, name, source_type, data_type, is_active)
                VALUES (?, ?, ?, ?, ?)
                """, "ds1", "Dataset 1", "MALAGA_OPEN_DATA", "GeoJSON", true);

        // contexto_urbano schema: feature_id (NOT NULL, UNIQUE), source_table
        // (NOT NULL), name (NOT NULL), type (nullable), category (nullable).
        // There is NO is_active column here.
        jdbc.update("""
                INSERT INTO urban_context.contexto_urbano
                    (feature_id, source_table, name, type, category)
                VALUES (?, ?, ?, ?, ?)
                """, "FID_001", "barrios", "Centro", "barrio", "administrativo");

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT feature_id, name, type FROM urban_context.contexto_urbano");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("feature_id", "FID_001")
                .containsEntry("type", "barrio");
    }

    @Test
    void persisteYLeeObservaciones() {
        // 1) Dataset required by the FK on observations.dataset_id.
        jdbc.update("""
                INSERT INTO urban_context.datasets
                    (dataset_id, name, source_type, data_type, is_active, version)
                VALUES (?, ?, ?, ?, ?, ?)
                """, "aemet", "AEMET Observaciones", "AEMET", "JSON", true, "2024-Q4");

        // 2) Resolve the generated id instead of hard-coding 1
        //    (keeps the test resilient if TRUNCATE ... RESTART IDENTITY ever changes).
        Integer datasetId = jdbc.queryForObject(
                "SELECT id FROM urban_context.datasets WHERE dataset_id = ?",
                Integer.class, "aemet");

        // 3) `"timestamp"` is a reserved word in PostgreSQL and the column is
        //    created quoted in the migration, so it must be quoted here too.
        jdbc.update("""
                INSERT INTO urban_context.observations
                    (feature_id, dataset_id, "timestamp", temperature_celsius, humidity_percent)
                VALUES (?, ?, now(), ?, ?)
                """, "obs_001", datasetId, 22.5, 65.2);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT feature_id, temperature_celsius FROM urban_context.observations");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("feature_id", "obs_001")
                .containsEntry("temperature_celsius", 22.5);
    }
}