package es.grupo18.urbanpulse.shared.storage.integration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.TestPropertySource;

import es.grupo18.urbanpulse.shared.storage.StorageProperties;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Diagnóstico manual de solo lectura contra un entorno de prueba expresamente identificado. */
@EnabledIfSystemProperty(named = "urbanpulse.neon.profile", matches = "connectivity")
@EnabledIfEnvironmentVariable(named = "NEON_CONNECTIVITY_TEST_AUTHORIZED", matches = "true")
@EnabledIfEnvironmentVariable(named = "NEON_TEST_JDBC_URL", matches = "jdbc:postgresql://\\S+")
@EnabledIfEnvironmentVariable(named = "NEON_TEST_DB_USER", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "NEON_TEST_DB_PASSWORD", matches = ".*\\S.*")
@EnabledIfEnvironmentVariable(named = "NEON_TEST_ENVIRONMENT", matches = "disposable")
@EnabledIfEnvironmentVariable(named = "AWS_ENDPOINT_URL_S3", matches = "https://\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_REGION", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_ACCESS_KEY_ID", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_SECRET_ACCESS_KEY", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "STORAGE_BUCKET", matches = "\\S+")
@SpringBootTest
@TestPropertySource(locations = "classpath:application-test.properties", properties = {
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.datasource.url=${NEON_TEST_JDBC_URL}", "spring.datasource.username=${NEON_TEST_DB_USER}",
        "spring.datasource.password=${NEON_TEST_DB_PASSWORD}", "spring.datasource.hikari.read-only=true",
        "storage.s3.endpoint=${AWS_ENDPOINT_URL_S3}", "storage.s3.region=${AWS_REGION}",
        "storage.s3.bucket=${STORAGE_BUCKET}" })
class NeonConnectivityIT {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private S3Client s3Client;

    @Autowired
    private StorageProperties storageProperties;

    @Test
    void postgresConnectionWorks() throws Exception {

        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("SELECT current_database(), current_user");
                ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());

            assertEquals("urban-pulse", result.getString(1));
            assertEquals(System.getenv("NEON_TEST_DB_USER"), result.getString(2));
        }
    }

    @Test
    void objectStorageIsAccessible() {

        HeadBucketRequest request = HeadBucketRequest.builder().bucket(storageProperties.bucket()).build();

        assertDoesNotThrow(() -> s3Client.headBucket(request));
    }
}
