package es.grupo18.urbanpulse.attachment.integration;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Las respuestas de autorización o disponibilidad no demuestran que se haya
 * retirado el objeto.
 */
class StorageDeletionTest {
    @Test
    void onlyMissingObjectProvesDeletion() {
        NeonAttachmentStorageIT.assertMissingKey(error(404, "NoSuchKey"));
        for (var failure : java.util.List.of(error(403, "AccessDenied"), error(503, "ServiceUnavailable"),
                error(404, "NoSuchBucket"))) {
            assertThatThrownBy(() -> NeonAttachmentStorageIT.assertMissingKey(failure))
                    .isInstanceOf(AssertionError.class);
        }
    }

    private static S3Exception error(int status, String code) {
        return (S3Exception) S3Exception.builder().statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build()).build();
    }
}
