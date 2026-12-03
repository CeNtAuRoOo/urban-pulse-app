package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import es.grupo18.urbanpulse.audit.messaging.*;

class EventContractTest {
    private final EventContract contract = new EventContract(Validation.buildDefaultValidatorFactory().getValidator());
    static final String VALID = """
        {"id":"019b0000-0000-7000-8000-000000000100","schemaVersion":1,"source":"urbanpulse-backend",
         "action":"REPORT_CREATED","resourceType":"REPORT","resourceId":"019b0000-0000-7000-8000-000000000030",
         "reportId":"019b0000-0000-7000-8000-000000000030","incidentId":"019b0000-0000-7000-8000-000000000020",
         "occurredAt":"2026-11-30T10:00:00Z","details":{"version":"0"}}
        """;
    @Test void acceptsVersionedEventWithoutSystemActor() { assertThat(decode(VALID).schemaVersion()).isEqualTo(1); }
    @ParameterizedTest @ValueSource(strings = {"report-created", "reassociation", "invalid-version", "invalid-sensitive-field"})
    void publishedExamplesMatchRuntimeContract(String example) throws Exception {
        try (var input = getClass().getResourceAsStream("/examples/" + example + ".json")) {
            assertThat(input).isNotNull();
            byte[] body = input.readAllBytes();
            if (example.startsWith("invalid-")) assertThatThrownBy(() -> contract.decode(body)).isInstanceOf(InvalidEventException.class);
            else assertThat(contract.decode(body)).isNotNull();
        }
    }
    @ParameterizedTest @ValueSource(strings = {"2", "1.1", "\"1\"", "null"})
    void rejectsUnsupportedOrCoercedVersion(String value) { rejects(VALID.replace("\"schemaVersion\":1", "\"schemaVersion\":" + value)); }
    @Test void rejectsSecretsUnknownKeysAndNonStringDetails() {
        rejects(VALID.replace("\"version\":\"0\"", "\"password\":\"secret\""));
        rejects(VALID.replace("\"version\":\"0\"", "\"version\":0"));
        rejects(VALID.replace("\"version\":\"0\"", "\"version\":null"));
        rejects(VALID.replace("\"details\":", "\"email\":\"x@test\",\"details\":"));
    }
    @Test void rejectsDuplicateKeysTrailingTokensAndOversizedMessages() {
        rejects(VALID.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"));
        rejects(VALID + "{}"); rejects(" ".repeat(32769));
    }
    @Test void rejectsAmbiguousUuidPrecisionAndTimezone() {
        rejects(VALID.replace("019b0000-0000-7000-8000-000000000100", "019b0000-0000-4000-8000-000000000100"));
        rejects(VALID.replace("10:00:00Z", "10:00:00.1234567Z"));
        rejects(VALID.replace("10:00:00Z", "10:00:00.123456000Z"));
        rejects(VALID.replace("10:00:00Z", "10:00:00+00:00"));
        rejects(VALID.replace("019b0000-0000-7000-8000-000000000030", "1-1-1-1-1"));
    }
    @Test void requiresConsistentReferencesAndKnownAction() {
        rejects(VALID.replace("\"resourceType\":\"REPORT\"", "\"resourceType\":\"INCIDENT\""));
        rejects(VALID.replace("REPORT_CREATED", "UNKNOWN"));
        rejects(VALID.replace("\"reportId\":\"019b0000-0000-7000-8000-000000000030\",", ""));
    }
    private AuditMessage decode(String body) { return contract.decode(body.getBytes(StandardCharsets.UTF_8)); }
    private void rejects(String body) { assertThatThrownBy(() -> decode(body)).isInstanceOf(InvalidEventException.class); }
}
