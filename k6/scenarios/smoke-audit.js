// Ensayo para la red aislada de compose.audit-integration.yaml tras integration-e2e.mjs.
import http from "k6/http";
import { check, fail } from "k6";
import { historyItem, userProfile } from "../lib/checks.js";
import { isUuid } from "../lib/contracts.js";

export const options = { vus: 1, iterations: 1, thresholds: { checks: ["rate==1"], http_req_failed: ["rate==0"] } };
const backend = "http://backend:8080/api/v1";
const audit = "http://audit-service:8081/api/v1";

function verify(label, valid) {
  if (!check(valid, { [label]: value => !!value })) fail(label);
}
function read(url, token, name, status = 200, body = null) {
  const response = http.request(body ? "POST" : "GET", url, body, {
    redirects: 0, timeout: "10s", tags: { name }, responseCallback: http.expectedStatuses(status),
    headers: token ? { Authorization: "Bearer " + token } : { "Content-Type": "application/json" },
  });
  verify(name, response.status === status);
  return response.json();
}
export default function () {
  const users = {};
  for (const role of ["citizen", "operator", "admin", "auditor"]) {
    users[role] = read(backend + "/auth/login", null, "Acceso " + role, 200,
      JSON.stringify({ email: "demo." + role + "@urbanpulse.test", password: "demo-password" }));
  }
  const { citizen, auditor, admin, operator } = users;
  const me = read(backend + "/users/me", auditor.accessToken, "Perfil");
  verify("Rol vigente", userProfile(me, { subject: auditor.user.id, role: "AUDITOR" }));
  const reports = read(backend + "/reports/mine", citizen.accessToken, "Reportes propios");
  const report = reports.data[0];
  verify("Reporte independiente", report && isUuid(report.reportId) && report.incidentId !== report.reportId);
  const path = audit + "/reports/" + report.reportId + "/history";
  const history = read(path, citizen.accessToken, "Historial propio");
  verify("Historial público", history.data.length > 0 && history.data.every(item => historyItem(item, citizen.user.id)));
  read(path, auditor.accessToken, "Sin permiso funcional", 404);
  const query = "?reportId=" + report.reportId;
  for (const { accessToken } of [admin, auditor]) {
    const list = read(audit + "/audit-events" + query, accessToken, "Listado filtrado");
    const stats = read(audit + "/audit-statistics" + query, accessToken, "Estadísticas");
    verify("Total filtrado", stats.totalEvents > 0 && stats.totalEvents === list.pagination.totalItems);
    const item = read(audit + "/audit-events/" + list.data[0].id, accessToken, "Detalle del evento");
    verify("Referencias del reporte", item.reportId === report.reportId && item.id === list.data[0].id);
  }
  for (const user of [operator, citizen]) read(audit + "/audit-events", user.accessToken, "Sin acceso general", 403);
}
