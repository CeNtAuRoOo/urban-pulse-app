package es.grupo18.urbanpulse.attachment.integration;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.attachment.service.ObjectStorageService;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ensayo manual de escritura en un bucket desechable. Requiere perfil,
 * consentimiento y destino explícitos.
 */
@EnabledIfSystemProperty(named = "urbanpulse.neon.profile", matches = "storage")
@EnabledIfEnvironmentVariable(named = "NEON_STORAGE_TEST_AUTHORIZED", matches = "true")
@EnabledIfEnvironmentVariable(named = "NEON_TEST_ENVIRONMENT", matches = "disposable")
@EnabledIfEnvironmentVariable(named = "AWS_ENDPOINT_URL_S3", matches = "https://\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_REGION", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_ACCESS_KEY_ID", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "AWS_SECRET_ACCESS_KEY", matches = "\\S+")
@EnabledIfEnvironmentVariable(named = "STORAGE_BUCKET", matches = "\\S+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "security.email-verification.cleanup-cron=-", "spring.mail.port=2525" })
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class NeonAttachmentStorageIT {

    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("storage.s3.endpoint", () -> System.getenv("AWS_ENDPOINT_URL_S3"));
        registry.add("storage.s3.region", () -> System.getenv("AWS_REGION"));
        registry.add("storage.s3.bucket", () -> System.getenv("STORAGE_BUCKET"));
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private ObjectStorageService storage;

    @Test
    void uploadDownloadAndDeleteAttachment() {

        String storageKey = "test-" + UUID.randomUUID();
        byte[] originalData = new byte[] { 10, 20, 30, 40, 50, 60 };

        try {
            storage.upload(storageKey, originalData, "application/octet-stream");
            byte[] downloaded = storage.download(storageKey);
            assertThat(downloaded).isNotNull().isEqualTo(originalData);
        } finally {
            storage.delete(storageKey);
        }

        assertThatThrownBy(() -> storage.download(storageKey))
                .isInstanceOfSatisfying(S3Exception.class, NeonAttachmentStorageIT::assertMissingKey);
    }

    static void assertMissingKey(S3Exception error) {
        assertThat(error.statusCode()).isEqualTo(404);
        assertThat(error.awsErrorDetails()).isNotNull();
        assertThat(error.awsErrorDetails().errorCode()).isEqualTo("NoSuchKey");
    }
}
