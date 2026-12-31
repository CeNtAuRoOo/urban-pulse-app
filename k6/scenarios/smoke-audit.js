import http from "k6/http";
import { check, fail } from "k6";
import { Counter } from "k6/metrics";
import { cursorPage, historyItem, reportSummary, userProfile } from "../lib/checks.js";
import { isUuid, shape, timestamp } from "../lib/contracts.js";
import { auditBaseUrl, baseUrl, query } from "../lib/config.js";
import { header } from "../lib/headers.js";
import { ranking } from "../lib/fixtures.js";

const completed = new Counter("audit_completed");
export const options = {
  vus: 1, iterations: 1, maxRedirects: 0,
  thresholds: { checks: ["rate==1"], http_req_failed: ["rate==0"], audit_completed: ["count==1"] },
  systemTags: ["status", "method", "name", "check", "scenario", "expected_response", "error_code"],
};
const backend = baseUrl + "/api/v1";
const audit = auditBaseUrl + "/api/v1";

function verify(label, valid) {
  if (!check(valid, { [label]: value => !!value }, { traffic: "nominal" })) fail(label);
}

function read(url, token, name, status = 200, body = null) {
  const response = http.request(body ? "POST" : "GET", url, body, {
    redirects: 0, timeout: "10s", tags: { name, operation: name, traffic: "nominal" },
    responseCallback: http.expectedStatuses(status),
    headers: token ? { Authorization: "Bearer " + token } : { "Content-Type": "application/json" },
  });
  verify(name, response.status === status);
  let value;
  try {
    value = response.json();
  } catch (_) {
    verify("JSON de " + name, false);
  }
  const media = header(response, "Content-Type").split(";")[0].toLowerCase();
  verify("Representación de " + name, value && typeof value === "object" && (status === 200
    ? media === "application/json"
    : media === "application/problem+json" && value.status === status && typeof value.title === "string"));
  return value;
}

function validSession(data, role) {
  return shape(data, ["accessToken", "tokenType", "expiresIn", "user"]) &&
    typeof data.accessToken === "string" && data.accessToken.trim().length > 0 &&
    data.tokenType === "Bearer" && data.expiresIn > 0 &&
    shape(data.user, ["id", "displayName", "emailVerified", "roles"]) && isUuid(data.user.id) &&
    typeof data.user.displayName === "string" && data.user.emailVerified === true &&
    Array.isArray(data.user.roles) && data.user.roles.includes(role.toUpperCase());
}

export default function () {
  completed.add(0);
  const users = {};
  for (const role of ["citizen", "operator", "admin", "auditor"]) {
    const data = read(backend + "/auth/login", null, "login_" + role, 200,
      JSON.stringify({ email: "demo." + role + "@urbanpulse.test", password: "demo-password" }));
    verify("Sesión " + role, validSession(data, role));
    users[role] = data;
  }
  const { citizen, auditor, admin, operator } = users;
  const me = read(backend + "/users/me", auditor.accessToken, "profile");
  verify("Rol vigente", userProfile(me, { subject: auditor.user.id, role: "AUDITOR" }));
  const reports = read(backend + "/reports/mine", citizen.accessToken, "mine");
  verify("Reportes propios", cursorPage(reports, 20, reportSummary) && reports.data.length > 0);
  const report = reports.data[0];
  verify("Primer reporte de control", report.incidentId === ranking.candidate);
  const path = audit + "/reports/" + report.reportId + "/history";
  const history = read(path, citizen.accessToken, "history");
  verify("Historial público", cursorPage(history, 20, item => historyItem(item, citizen.user.id)) &&
    history.data.length === 1 && history.data[0].eventType === "CREATED" &&
    history.data[0].actor?.id === citizen.user.id && history.data[0].details.version === "0");
  read(path, auditor.accessToken, "history_forbidden", 404);
  const fromDate = report.createdAt.slice(0, 10) + "T00:00:00Z";
  const toDate = report.createdAt.slice(0, 10) + "T23:59:59.999999Z";
  const filter = "?" + query({ reportId: report.reportId, fromDate, toDate });
  const expected = item => item && item.id === history.data[0].id && item.reportId === report.reportId &&
    item.incidentId === report.incidentId && item.actorUserId === citizen.user.id &&
    item.resourceType === "REPORT" && item.resourceId === report.reportId && item.action === "REPORT_CREATED" &&
    isUuid(item.requestId) && item.occurredAt === report.createdAt && timestamp(item.receivedAt) &&
    item.details?.version === "0";
  for (const { accessToken } of [admin, auditor]) {
    const list = read(audit + "/audit-events" + filter, accessToken, "audit_events");
    verify("Alta con el mismo actor y recurso", cursorPage(list, 20, expected) && list.data.length === 1);
    const stats = read(audit + "/audit-statistics" + filter, accessToken, "audit_statistics");
    verify("Estadísticas del día UTC", stats.totalEvents === list.data.length &&
      stats.fromDate === fromDate && stats.toDate === toDate &&
      [stats.byAction, stats.byResourceType, stats.byDay].every(rows =>
        Array.isArray(rows) && rows.length === 1 && rows[0]?.count === 1) &&
      stats.byAction[0].key === "REPORT_CREATED" && stats.byResourceType[0].key === "REPORT" &&
      stats.byDay[0].key === fromDate.slice(0, 10));
    const item = read(audit + "/audit-events/" + list.data[0].id, accessToken, "audit_detail");
    verify("Detalle del mismo hecho", expected(item) && item.requestId === list.data[0].requestId);
  }
  for (const user of [operator, citizen]) read(audit + "/audit-events", user.accessToken, "events_forbidden", 403);
  completed.add(1);
}
