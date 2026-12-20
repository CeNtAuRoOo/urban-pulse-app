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
    static final String V2 = VALID.replace("000000000100", "000000000101")
            .replace("\"schemaVersion\":1",
                    "\"schemaVersion\":2,\"requestId\":\"019b0000-0000-7000-8000-000000000102\"");

    @Test void acceptsVersionedEventWithoutSystemActor() { assertThat(decode(VALID).schemaVersion()).isEqualTo(1); }
    @ParameterizedTest @ValueSource(strings = {"report-created", "reassociation", "category-updated-v2", "category-renamed-v2",
            "invalid-version", "invalid-sensitive-field"})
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
        rejects(VALID + "{}");
        var limit = VALID + " ".repeat(32768 - VALID.getBytes(StandardCharsets.UTF_8).length);
        assertThat(decode(limit)).isEqualTo(decode(VALID));
        rejects(limit + " ");
        byte[] malformed = VALID.getBytes(StandardCharsets.UTF_8);
        malformed[VALID.indexOf("version")] = (byte) 0xf0;
        assertThatThrownBy(() -> contract.decode(malformed)).isInstanceOf(InvalidEventException.class);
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
    @Test void transitionPairsAreCheckedWithoutAssumingOrderOrRequiringAnAssignment() {
        var statuses = java.util.List.of("PENDING", "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED",
                "IN_PROGRESS", "RESOLVED", "CLOSED");
        var pairs = java.util.Set.of("01", "12", "23", "21", "32", "31", "34", "41", "45");
        for (int i = 0; i < statuses.size(); i++) {
            for (int j = 0; j < statuses.size(); j++) {
                String refs = "\"fromStatus\":\"" + statuses.get(i) + "\",\"toStatus\":\"" + statuses.get(j) + "\"";
                String body = change(V2, refs + ",\"changeId\":\"019b0000-0000-7000-8000-000000000103\"");
                String assigned = body.replace("\"changeId\"",
                        "\"assignmentId\":\"019b0000-0000-7000-8000-000000000104\",\"changeId\"");
                if (pairs.contains("" + i + j)) {
                    assertThat(decode(change(VALID, refs)).schemaVersion()).isOne();
                    assertThat(decode(body).schemaVersion()).isEqualTo(2);
                    if (i == 0 || i == 4) rejects(assigned);
                    else assertThat(decode(assigned).details()).containsKey("assignmentId");
                } else {
                    rejects(body);
                    rejects(assigned);
                }
            }
        }
    }

    private static String change(String envelope, String details) {
        return envelope.replace("REPORT_CREATED", "INCIDENT_STATUS_CHANGED")
                .replace("\"REPORT\"", "\"INCIDENT\"")
                .replace("\"reportId\":\"019b0000-0000-7000-8000-000000000030\",", "")
                .replace("000000000030", "000000000020").replace("\"version\":\"0\"", details);
    }

    @Test void assignmentMustNameExactlyOneTarget() {
        String body = V2.replace("REPORT_CREATED", "WORK_ASSIGNED").replace("\"REPORT\"", "\"ASSIGNMENT\"")
                .replace("\"reportId\":\"019b0000-0000-7000-8000-000000000030\",", "")
                .replace("\"version\":\"0\"", "\"departmentId\":\"019b0000-0000-7000-8000-000000000011\"");
        rejects(body);
        var team = body.replace("\"departmentId\"", "\"teamId\":\"019b0000-0000-7000-8000-000000000012\",\"departmentId\"");
        assertThat(decode(team).details()).containsKey("teamId");
        assertThat(decode(team.replace("teamId", "technicianMembershipId")).details()).containsKey("technicianMembershipId");
        rejects(team.replace("\"departmentId\"", "\"technicianMembershipId\":\"019b0000-0000-7000-8000-000000000013\",\"departmentId\""));
    }

    @Test void textIsCountedByCodePointWithoutChangingItsContents() {
        var value = "🧱";
        var legacy = VALID.replace("\"details\"", "\"summary\":\"" + value.repeat(500)
                + "\",\"requestId\":\"" + value.repeat(128) + "\",\"details\"");
        assertThat(decode(legacy).summary()).isEqualTo(value.repeat(500));
        rejects(legacy.replace("\"summary\":\"", "\"summary\":\"a"));
        rejects(legacy.replace("\"requestId\":\"", "\"requestId\":\"a"));
        for (String invalid : java.util.List.of("\\u0000", "\\ud800", "\\udfff")) {
            rejects(VALID.replace("\"details\"", "\"summary\":\"" + invalid + "\",\"details\""));
            rejects(VALID.replace("\"details\"", "\"requestId\":\"" + invalid + "\",\"details\""));
        }
        for (String envelope : java.util.List.of(VALID, V2)) {
            var template = envelope.replace("REPORT_CREATED", "REPORT_REVIEWED")
                    .replace("\"version\":\"0\"", "\"version\":\"1\",\"reviewId\":\"019b0000-0000-7000-8000-000000000031\","
                            + "\"decision\":\"REJECT\",\"status\":\"REJECTED\",\"reason\":\"{text}\"");
            var valid = " " + value.repeat(1998) + " ";
            assertThat(decode(template.replace("{text}", valid)).details().get("reason")).isEqualTo(valid);
            rejects(template.replace("{text}", valid + value));
            for (String invalid : java.util.List.of("\\u0000", "\\ud800", "\\udfff")) {
                rejects(template.replace("{text}", invalid + "motivo"));
            }
        }
    }

    private AuditMessage decode(String body) { return contract.decode(body.getBytes(StandardCharsets.UTF_8)); }
    private void rejects(String body) { assertThatThrownBy(() -> decode(body)).isInstanceOf(InvalidEventException.class); }
}
