package es.grupo18.urbanpulse.audit.messaging;

import java.time.temporal.ChronoUnit;
import java.util.*;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/** Lista cerrada de acciones y campos por versión del contrato de transporte. */
@Component
public class EventContract {
    /**
     * Define las únicas claves válidas para una acción y el tipo de su recurso.
     *
     * @param resource tipo de recurso de la acción
     * @param required propiedades obligatorias de details
     * @param optional otras propiedades admitidas
     */
    public record Rule(String resource, Set<String> required, Set<String> optional) {
        Set<String> allowed() {
            var result = new HashSet<>(required); result.addAll(optional); return result;
        }
    }
    private static Rule rule(String resource, String required, String optional) {
        return new Rule(resource, words(required), words(optional));
    }
    private static Set<String> words(String value) {
        return value.isEmpty() ? Set.of() : Set.of(value.split(" "));
    }
    /** Catálogo histórico cerrado de v1. */
    public static final Map<String, Rule> RULES = Map.ofEntries(
        Map.entry("REPORT_CREATED", rule("REPORT", "version", "")),
        Map.entry("REPORT_UPDATED", rule("REPORT", "version", "")),
        Map.entry("REPORT_REVIEWED", rule("REPORT", "reviewId decision version status", "reason previousCategoryId categoryId")),
        Map.entry("REPORT_INFORMATION_RESPONDED", rule("REPORT", "reviewId responseId version status", "")),
        Map.entry("INCIDENT_PRIORITY_CHANGED", rule("INCIDENT", "decisionId priority version", "previousPriority reason departmentId")),
        Map.entry("ATTACHMENT_CREATED", rule("ATTACHMENT", "", "")),
        Map.entry("ATTACHMENT_DELETED", rule("ATTACHMENT", "", "")),
        Map.entry("STAFF_INVITATION_CREATED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("STAFF_INVITATION_REDEEMED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("STAFF_INVITATION_REVOKED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("REPORT_REASSOCIATED", rule("REPORT", "originIncidentId destinationIncidentId", "reason")),
        Map.entry("DEPARTMENT_REFERRED", rule("INCIDENT", "toDepartmentId", "reason")),
        Map.entry("DEPARTMENT_TRANSFERRED", rule("INCIDENT", "fromDepartmentId toDepartmentId", "reason")),
        Map.entry("INCIDENT_STATUS_CHANGED", rule("INCIDENT", "fromStatus toStatus", "causeEventId reason")),
        Map.entry("USER_ACTIVATED", rule("USER", "", "")),
        Map.entry("USER_DEACTIVATED", rule("USER", "", "reason")),
        Map.entry("USER_ROLE_GRANTED", rule("USER", "role", "")),
        Map.entry("USER_ROLE_REVOKED", rule("USER", "role", "")),
        Map.entry("DEPARTMENT_MEMBERSHIP_STARTED", rule("DEPARTMENT_MEMBERSHIP", "userId departmentId role", "")),
        Map.entry("DEPARTMENT_MEMBERSHIP_ENDED", rule("DEPARTMENT_MEMBERSHIP", "userId departmentId role", "")),
        Map.entry("URBAN_ASSET_ASSOCIATED", rule("INCIDENT", "assetId", "")),
        Map.entry("URBAN_ASSET_DISSOCIATED", rule("INCIDENT", "assetId", "reason")),
        Map.entry("TECHNICAL_EVIDENCE_CREATED", rule("TECHNICAL_EVIDENCE", "", "")),
        Map.entry("TECHNICAL_EVIDENCE_DELETED", rule("TECHNICAL_EVIDENCE", "", ""))
    );
    private final Validator validator;
    private final JsonMapper mapper = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .withCoercionConfig(LogicalType.Textual, c -> c
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
        .build();

    /**
     * Combina las restricciones del sobre con las reglas específicas de cada versión.
     *
     * @param validator restricciones comunes del sobre
     */
    public EventContract(Validator validator) { this.validator = validator; }

    /**
     * Comprueba UTF-8 estricto, unicidad de claves, versión y coherencia de las referencias antes de acceder a SQL.
     * Conserva la semántica v1 y aplica el catálogo ampliado solo en v2. Corresponde al consumidor
     * contrastar la versión con la cola de procedencia.
     * @param body mensaje original UTF-8 de hasta 32 KiB
     * @return hecho validado, sin normalizar el texto histórico
     * @throws InvalidEventException error permanente de contrato
     */
    public AuditMessage decode(byte[] body) {
        if (body == null || body.length > 32768) throw invalid();
        try {
            var text = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(body));
            var tree = mapper.readTree(text.toString());
            if (!tree.isObject() || !tree.path("schemaVersion").isIntegralNumber()) throw invalid();
            // Contrato UTC explícito, sin pérdida silenciosa de precisión PostgreSQL.
            if (!tree.path("occurredAt").isString() || !tree.path("occurredAt").asString()
                    .matches("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,6})?Z")) throw invalid();
            for (String key : List.of("id", "actorUserId", "reportId", "incidentId")) {
                if (tree.hasNonNull(key)) canonicalUuid(tree.path(key).asString());
            }
            var event = mapper.treeToValue(tree, AuditMessage.class);
            validate(event);
            return event;
        } catch (java.nio.charset.CharacterCodingException | RuntimeException ex) { throw invalid(); }
    }

    /**
     * Comprueba el texto antes de insertarlo y aplica el mismo criterio a los filtros.
     *
     * @param value texto obligatorio, sin recorte ni sustitución
     * @param maximum límite de puntos de código de la columna o del contrato
     * @return si PostgreSQL puede representar el valor no vacío dentro del límite
     */
    public static boolean validText(String value, int maximum) {
        return value != null && !value.isEmpty() && value.codePointCount(0, value.length()) <= maximum
                && value.codePoints().noneMatch(c -> c == 0 || Character.getType(c) == Character.SURROGATE);
    }

    /**
     * Valida el hecho en memoria según su propio contrato, sin reproducir transiciones de negocio.
     *
     * @param e hecho deserializado, sin presuponer orden de entrega ni consultar el dominio actual
     * @throws InvalidEventException si incumple una regla de su versión
     */
    public void validate(AuditMessage e) {
        if (e == null || !validator.validate(e).isEmpty()) throw invalid();
        if (e.requestId() != null && !validText(e.requestId(), 128)
                || e.summary() != null && !validText(e.summary(), 500)) throw invalid();
        if (e.id().version() != 7 || e.id().variant() != 2
                || !e.occurredAt().equals(e.occurredAt().truncatedTo(ChronoUnit.MICROS))) throw invalid();
        Rule rule = (e.schemaVersion() == 1 ? RULES : EventRulesV2.RULES).get(e.action());
        if (rule == null || !rule.resource().equals(e.resourceType())) throw invalid();
        canonicalUuid(e.resourceId());
        if (!e.details().keySet().containsAll(rule.required()) || !rule.allowed().containsAll(e.details().keySet())) throw invalid();
        e.details().forEach((key, value) -> {
            if (!validText(value, 2000) || value.isBlank()) throw invalid();
            if (key.endsWith("Id") && !key.equals("assetId")) canonicalUuid(value);
            if (Set.of("version", "assetId").contains(key) && !value.matches("[0-9]{1,19}")) throw invalid();
            if (Set.of("priority", "previousPriority").contains(key)
                    && !Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL").contains(value)) throw invalid();
            if (key.equals("status") && !Set.of("REPORTED", "AWAITING_INFORMATION", "VALIDATED", "REJECTED").contains(value)) throw invalid();
            if (Set.of("fromStatus", "toStatus").contains(key) && !Set.of("PENDING", "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED").contains(value)) throw invalid();
            if (key.equals("role") && !Set.of("CITIZEN", "ADMIN", "AUDITOR", "OPERATOR", "TECHNICIAN", "DEPARTMENT_COORDINATOR").contains(value)) throw invalid();
        });
        if (e.resourceType().equals("REPORT") && (e.reportId() == null || !e.reportId().toString().equals(e.resourceId()) || e.incidentId() == null)) throw invalid();
        if (e.resourceType().equals("INCIDENT") && (e.incidentId() == null || !e.incidentId().toString().equals(e.resourceId()) || e.reportId() != null)) throw invalid();
        if (e.resourceType().equals("ATTACHMENT") && (e.reportId() == null || e.incidentId() == null)) throw invalid();
        if (e.resourceType().equals("TECHNICAL_EVIDENCE") && (e.incidentId() == null || e.reportId() != null)) throw invalid();
        if (Set.of("USER", "StaffInvitation", "DEPARTMENT_MEMBERSHIP").contains(e.resourceType()) && (e.reportId() != null || e.incidentId() != null)) throw invalid();
        if (e.action().equals("REPORT_REVIEWED")) {
            String decision = e.details().get("decision");
            String status = Map.of("VALIDATE", "VALIDATED", "REJECT", "REJECTED", "REQUEST_INFORMATION", "AWAITING_INFORMATION").get(decision);
            if (status == null || !status.equals(e.details().get("status"))) throw invalid();
            if ("VALIDATE".equals(decision) == e.details().containsKey("reason")) throw invalid();
        }
        if (e.action().equals("REPORT_INFORMATION_RESPONDED") && !"REPORTED".equals(e.details().get("status"))) throw invalid();
        if (e.action().equals("REPORT_REASSOCIATED") && (!e.incidentId().toString().equals(e.details().get("destinationIncidentId"))
                || e.details().get("originIncidentId").equals(e.details().get("destinationIncidentId")))) throw invalid();
        if (e.resourceType().equals("StaffInvitation")) {
            boolean departmental = Set.of("TECHNICIAN", "DEPARTMENT_COORDINATOR").contains(e.details().get("role"));
            if ("CITIZEN".equals(e.details().get("role")) || !Objects.equals(e.details().get("scope"), departmental ? "DEPARTMENT" : "GLOBAL")
                    || departmental != e.details().containsKey("departmentId")) throw invalid();
        }
        if (e.resourceType().equals("DEPARTMENT_MEMBERSHIP") && !Set.of("TECHNICIAN", "DEPARTMENT_COORDINATOR").contains(e.details().get("role"))) throw invalid();
        if (e.action().startsWith("USER_ROLE_") && !Set.of("CITIZEN", "OPERATOR", "ADMIN", "AUDITOR").contains(e.details().get("role"))) throw invalid();
        if (e.schemaVersion() == 2) validateV2(e);
    }

    private void validateV2(AuditMessage e) {
        if (e.summary() != null || e.requestId() == null) throw invalid();
        UUID correlation = canonicalUuid(e.requestId());
        if (correlation.equals(e.id()) || e.requestId().equals(e.resourceId())
                || e.details().containsValue(e.requestId())) throw invalid();
        if (Set.of("ASSIGNMENT", "COMMENT").contains(e.resourceType())
                && (e.incidentId() == null || e.reportId() != null)) throw invalid();
        if (Set.of("TEAM", "TEAM_MEMBERSHIP", "DEPARTMENT", "CATEGORY").contains(e.resourceType())
                && (e.reportId() != null || e.incidentId() != null)) throw invalid();
        for (String key : Set.of("active", "previousActive")) {
            if (e.details().containsKey(key) && !Set.of("true", "false").contains(e.details().get(key))) throw invalid();
        }
        for (String key : Set.of("nameChanged", "codeChanged", "descriptionChanged")) {
            if (e.details().containsKey(key) && !"true".equals(e.details().get(key))) throw invalid();
        }
        if (e.action().equals("WORK_ASSIGNED") && (e.details().containsKey("teamId")
                == e.details().containsKey("technicianMembershipId"))) throw invalid();
        if (e.action().equals("WORK_ENDED") && !Set.of("REASSIGNED", "WITHDRAWN", "RESOLVED")
                .contains(e.details().get("outcome"))) throw invalid();
        if (e.action().equals("COMMENT_CREATED") && !Set.of("INTERNAL", "PUBLIC")
                .contains(e.details().get("visibility"))) throw invalid();
        if (e.action().equals("INCIDENT_STATUS_CHANGED")) {
            String from = e.details().get("fromStatus");
            if (!EventRulesV2.TRANSITIONS.getOrDefault(from, Set.of()).contains(e.details().get("toStatus")))
                throw invalid();
            if (Set.of("PENDING", "RESOLVED").contains(from) && e.details().containsKey("assignmentId"))
                throw invalid();
        }
        if (e.action().equals("DEPARTMENT_TRANSFERRED") && e.details().get("fromDepartmentId").equals(e.details().get("toDepartmentId"))) throw invalid();
    }

    /**
     * Exige la representación UUID de los mensajes, incluidas las referencias de los detalles.
     *
     * @param value referencia textual sin abreviar
     * @return UUID con la misma representación canónica minúscula
     * @throws IllegalArgumentException si no se puede interpretar el UUID
     * @throws InvalidEventException si la representación no es canónica
     */
    public static UUID canonicalUuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw invalid();
        return id;
    }
    private static InvalidEventException invalid() { return new InvalidEventException("INVALID_EVENT"); }
}
