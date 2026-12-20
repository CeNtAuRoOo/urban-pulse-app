package es.grupo18.urbanpulse.audit.messaging;

import java.util.Map;
import java.util.Set;

/** Catálogo v2 cerrado. Los textos internos se sustituyen por referencias de hechos. */
public final class EventRulesV2 {
    private EventRulesV2() { }
    private static EventContract.Rule rule(String resource, String required, String optional) {
        return new EventContract.Rule(resource, words(required), words(optional));
    }
    private static Set<String> words(String s) { return s.isEmpty() ? Set.of() : Set.of(s.split(" ")); }
    /** Transiciones con hecho propio. Aceptar y sustituir sin cambiar de estado no producen una transición. */
    static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "PENDING", Set.of("ASSIGNED_TO_DEPARTMENT"),
            "ASSIGNED_TO_DEPARTMENT", Set.of("WORK_ASSIGNED"),
            "WORK_ASSIGNED", Set.of("IN_PROGRESS", "ASSIGNED_TO_DEPARTMENT"),
            "IN_PROGRESS", Set.of("WORK_ASSIGNED", "ASSIGNED_TO_DEPARTMENT", "RESOLVED"),
            "RESOLVED", Set.of("ASSIGNED_TO_DEPARTMENT", "CLOSED"));

    /** Campos admitidos por acción v2, incluidos los opcionales ausentes en las primeras publicaciones. */
    public static final Map<String, EventContract.Rule> RULES = Map.ofEntries(
        Map.entry("REPORT_CREATED", rule("REPORT", "version", "")),
        Map.entry("REPORT_UPDATED", rule("REPORT", "version", "")),
        Map.entry("REPORT_REVIEWED", rule("REPORT", "reviewId decision version status", "reason previousCategoryId categoryId")),
        Map.entry("REPORT_INFORMATION_RESPONDED", rule("REPORT", "reviewId responseId version status", "")),
        Map.entry("REPORT_REASSOCIATED", rule("REPORT", "originIncidentId destinationIncidentId version", "")),
        Map.entry("INCIDENT_CREATED", rule("INCIDENT", "version", "categoryId")),
        Map.entry("INCIDENT_CLASSIFIED", rule("INCIDENT", "version", "previousCategoryId categoryId")),
        Map.entry("INCIDENT_ARCHIVED", rule("INCIDENT", "destinationIncidentId version", "")),
        Map.entry("INCIDENT_PRIORITY_CHANGED", rule("INCIDENT", "decisionId priority version", "previousPriority departmentId")),
        Map.entry("DEPARTMENT_REFERRED", rule("INCIDENT", "referralId toDepartmentId", "")),
        Map.entry("DEPARTMENT_TRANSFERRED", rule("INCIDENT", "referralId fromDepartmentId toDepartmentId", "")),
        Map.entry("INCIDENT_STATUS_CHANGED", rule("INCIDENT", "changeId fromStatus toStatus", "assignmentId")),
        Map.entry("ATTACHMENT_CREATED", rule("ATTACHMENT", "", "")),
        Map.entry("ATTACHMENT_DELETED", rule("ATTACHMENT", "", "")),
        Map.entry("TECHNICAL_EVIDENCE_CREATED", rule("TECHNICAL_EVIDENCE", "assignmentId", "")),
        Map.entry("TECHNICAL_EVIDENCE_DELETED", rule("TECHNICAL_EVIDENCE", "assignmentId", "")),
        Map.entry("WORK_ASSIGNED", rule("ASSIGNMENT", "departmentId", "teamId technicianMembershipId")),
        Map.entry("WORK_ACCEPTED", rule("ASSIGNMENT", "", "")),
        Map.entry("WORK_ENDED", rule("ASSIGNMENT", "outcome", "")),
        Map.entry("COMMENT_CREATED", rule("COMMENT", "visibility", "")),
        Map.entry("STAFF_INVITATION_CREATED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("STAFF_INVITATION_REDEEMED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("STAFF_INVITATION_REVOKED", rule("StaffInvitation", "role scope", "departmentId")),
        Map.entry("USER_ACTIVATED", rule("USER", "", "")),
        Map.entry("USER_DEACTIVATED", rule("USER", "", "")),
        Map.entry("USER_ROLE_GRANTED", rule("USER", "role", "")),
        Map.entry("USER_ROLE_REVOKED", rule("USER", "role", "")),
        Map.entry("DEPARTMENT_MEMBERSHIP_STARTED", rule("DEPARTMENT_MEMBERSHIP", "userId departmentId role", "")),
        Map.entry("DEPARTMENT_MEMBERSHIP_ENDED", rule("DEPARTMENT_MEMBERSHIP", "userId departmentId role", "")),
        Map.entry("TEAM_CREATED", rule("TEAM", "version departmentId active", "")),
        Map.entry("TEAM_UPDATED", rule("TEAM", "version departmentId active previousActive", "nameChanged codeChanged descriptionChanged")),
        Map.entry("TEAM_MEMBERSHIP_STARTED", rule("TEAM_MEMBERSHIP", "departmentId userId teamId technicianMembershipId", "")),
        Map.entry("TEAM_MEMBERSHIP_ENDED", rule("TEAM_MEMBERSHIP", "departmentId userId teamId technicianMembershipId", "")),
        Map.entry("DEPARTMENT_CREATED", rule("DEPARTMENT", "active", "")),
        Map.entry("DEPARTMENT_UPDATED", rule("DEPARTMENT", "active previousActive", "nameChanged codeChanged descriptionChanged")),
        Map.entry("CATEGORY_CREATED", rule("CATEGORY", "active", "")),
        Map.entry("CATEGORY_UPDATED", rule("CATEGORY", "active previousActive", "nameChanged descriptionChanged"))
    );
}
