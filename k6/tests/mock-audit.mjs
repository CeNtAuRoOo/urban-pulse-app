import { response } from "./harness.mjs";
import { ranking } from "../lib/fixtures.js";

const owner = "019a0000-0000-7000-8000-000000000001";
const profile = { id: owner, displayName: "Ciudadanía", emailVerified: true, roles: ["CITIZEN"] };
const user = role => ({ ...profile, id: owner.slice(0, -1) + ["", "citizen", "admin", "operator", "auditor"].indexOf(role),
  roles: role === "citizen" ? ["CITIZEN"] : ["CITIZEN", role.toUpperCase()] });
export const me = role => ({ ...user(role), email: "example@urbanpulse.test", active: true, createdAt: at });
const at = "2026-03-10T12:00:00Z";
const reportId = "019a0000-0000-7000-8000-000000000409";
const incidentId = ranking.candidate;
const id = "019a0000-0000-7000-8000-000000000509";
const report = { reportId, incidentId, title: "Control", createdAt: at, updatedAt: at, version: 0,
  status: "REPORTED", location: { coordinates: { latitude: 36.72, longitude: -4.42 } } };
const event = { id, reportId, actorUserId: owner, incidentId, resourceId: reportId, resourceType: "REPORT",
  action: "REPORT_CREATED", requestId: "019a0000-0000-7000-8000-000000000609", occurredAt: at,
  receivedAt: at, details: { version: "0" } };
const rows = key => [{ key, count: 1 }];
export const page = data => ({ data, pagination: { pageSize: 20, nextCursor: null } });

export function auditResponse(fault, { url, body, params }) {
  const path = new URL(url).pathname.slice("/api/v1".length);
  const role = params.headers.Authorization?.slice(7);
  const problem = status => response({ status, title: "Error" }, status, { "Content-Type": "application/problem+json" });
  if (path === "/auth/login") {
    const name = JSON.parse(body).email.split(".")[1].split("@")[0];
    return response({ user: user(name), tokenType: "Bearer", expiresIn: 3600,
      ...(fault === "token" ? {} : { accessToken: name }) });
  }
  if (path === "/users/me") return response(me(role));
  if (path === "/reports/mine") {
    if (fault === "json") return { ...response(null), json() { throw new SyntaxError("JSON incompleto"); } };
    return response(page(fault === "empty" ? [] : [report]));
  }
  if (path === "/reports/" + reportId + "/history") {
    if (role === "auditor") return problem(404);
    return response(page([{ id, eventType: "CREATED", occurredAt: at, summary: "Alta", details: event.details,
      actor: { id: owner, displayName: "Ciudadanía" } }]));
  }
  if (path === "/audit-events") {
    if (["citizen", "operator"].includes(role)) return problem(403);
    return response(page([event]));
  }
  if (path === "/audit-events/" + id) return response(fault === "detail" ? { ...event, reportId: owner } : event);
  if (path === "/audit-statistics") return response({ totalEvents: 1, fromDate: "2026-03-10T00:00:00Z",
    toDate: "2026-03-10T23:59:59.999999Z", byAction: rows("REPORT_CREATED"), byResourceType: rows("REPORT"),
    byDay: rows("2026-03-10") });
  throw new Error("Ruta inesperada " + path);
}
