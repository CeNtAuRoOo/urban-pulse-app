import { corrected, incidentId, routed, reportId } from "./fixtures.js";
import exec from "k6/execution";
import { group, sleep } from "k6";
import { request } from "./http.js";
import {
  category,
  department,
  membership,
  cursorPage,
  processingItem,
  historyItem,
  reportDetail,
  reportSummary,
  map,
  outcome,
  pageOf,
  strongEtag,
  userProfile,
} from "./checks.js";
import { isUuid, page, pageSize, pagination, pauseSeconds, staffQuery } from "./config.js";

export function profile(actor, traffic = "nominal") {
  return request(actor, "GET", "/users/me", "/users/me", "profile", (data) => userProfile(data, actor), {
    traffic,
  });
}

export function detail(actor, traffic = "nominal", id = actor.reportId) {
  return request(
    actor,
    "GET",
    `/reports/${id}`,
    "/reports/{reportId}",
    "detail",
    (data) => data.incidentId === actor.incidentId && reportDetail(data, id, actor.role === "CITIZEN" ? actor.subject : undefined),
    { traffic, extraChecks: { "ETag fuerte opaca": strongEtag } }
  );
}

export function preflight(actor, needsIncident = false) {
  if (!profile(actor, "preflight").ok) exec.test.abort("Preflight: cuenta, rol o verificación incorrectos.");
  if (!needsIncident) return {};
  const fixture = detail(actor, "preflight");
  if (!fixture.ok) exec.test.abort("Preflight: fixture inexistente, ajeno o detalle inválido.");
  const reporterId = fixture.data.reporter.id;
  const report = fixture.data;
  if (actor.reportId === corrected || actor.reportId === routed) {
    if (actor.reportId === routed && (report.assignedDepartment?.id !== reportId("202") ||
        report.incidentStatus !== "ASSIGNED_TO_DEPARTMENT" || report.status !== "VALIDATED" ||
        reporterId !== reportId("004"))) exec.test.abort("No se encontró la derivación de control.");
    if (actor.reportId === corrected && (report.version !== 1 || report.assignedDepartment ||
        report.status !== "REPORTED" || reporterId !== reportId("001"))) {
      exec.test.abort("No se encontró el reporte rectificado.");
    }
    awaitHistory({ ...actor, reporterId });
  }
  return { reporterId };
}

function awaitHistory(actor) {
  for (let attempt = 0; attempt < 30; attempt++) {
    const result = history(actor, actor.reportId, "preflight", 20);
    if (!result.ok) exec.test.abort("Historial de control incorrecto.");
    const items = result.data.data;
    const contains = type => items.some(item => item.eventType === type);
    const complete = actor.reportId === corrected
      ? items.some(item => item.eventType === "UPDATED" && item.details.version === "1")
      : contains("INFORMATION_RESPONDED") && contains("PRIORITY_CHANGED") && contains("DEPARTMENT_REFERRED") &&
        ["VALIDATE", "REQUEST_INFORMATION"].every(decision =>
          items.some(item => item.eventType === "REVIEWED" && item.details.decision === decision));
    if (contains("CREATED") && complete) return;
    sleep(1);
  }
  exec.test.abort("Faltan hechos de control tras esperar a la ingesta.");
}

export function categories(actor) {
  return request(actor, "GET", `/categories?${pagination}`, "/categories", "categories",
    data => pageOf(data, page, pageSize, category));
}

export function departments(actor) {
  return request(actor, "GET", `/departments?${pagination}`, "/departments", "departments",
    data => pageOf(data, page, pageSize, department));
}

export function mine(actor) {
  return request(actor, "GET", `/reports/mine?pageSize=${pageSize}`, "/reports/mine", "mine",
    data => cursorPage(data, pageSize, reportSummary));
}

export function staffList(actor, search = staffQuery()) {
  const filters = Object.fromEntries(
    search.split("&").map((pair) => pair.split("=").map(decodeURIComponent))
  );
  return request(actor, "GET", `/reports?${search}`, "/reports", "staff_list", (data) =>
    pageOf(
      data,
      page,
      pageSize,
      (item) =>
        reportSummary(item) && item.status === filters.status
    )
  );
}

export function history(actor, id = actor.reportId, traffic = "nominal", size = pageSize) {
  return request(
    actor,
    "GET",
    `/reports/${id}/history?pageSize=${size}`,
    "/reports/{reportId}/history",
    "history",
    (data) =>
      cursorPage(data, size, (item) =>
        historyItem(item, actor.role === "CITIZEN" ? actor.subject : actor.reporterId)
      ),
    { traffic }
  );
}

export function reviewOutcome(actor) {
  return request(
    actor,
    "GET",
    `/reports/${actor.reportId}/review-outcome`,
    "/reports/{reportId}/review-outcome",
    "review_outcome",
    (data) => outcome(data, actor.reportId)
  );
}

export function mapRead(actor, viewport) {
  return request(actor, "GET", `/map/incidents?${viewport.search}`, "/map/incidents", "map", (data) =>
    map(data, viewport.expectedId)
  );
}

export function mapPrivacy(actor) {
  if (![routed, corrected].includes(actor.reportId)) return;
  const global = actor.role !== "CITIZEN";
  for (const [suffix, lat, lon, own] of [["401", 36.7213, -4.4214, false], ["406", 36.746, -4.415, true]]) {
    const box = "minLat=" + (lat - 0.002) + "&minLon=" + (lon - 0.002) +
      "&maxLat=" + (lat + 0.002) + "&maxLon=" + (lon + 0.002) + "&zoom=18";
    const access = { detail: global, precision: global || own ? "EXACT" : "APPROXIMATE" };
    const result = request(actor, "GET", "/map/incidents?" + box, "/map/incidents", "map_privacy",
      data => map(data, incidentId(suffix), access), { traffic: "preflight" });
    if (!result.ok) exec.test.abort("La precisión o el acceso del marcador no se corresponde con el actor.");
  }
}

export function smoke(actor, viewport, search) {
  group("lectura por rol", () => {
    profile(actor);
    request(actor, "GET", "/users/me/department-memberships?pageSize=20", "/users/me/department-memberships",
      "memberships", data => cursorPage(data, 20, membership));
    categories(actor);
    departments(actor);
    mine(actor);
    detail(actor);
    history(actor);
    reviewOutcome(actor);
    if (actor.role !== "CITIZEN") staffList(actor, search);
  });
  group("mapa: una consulta", () => mapRead(actor, viewport));
}

export function weightedRead(actor, weights, search) {
  const operations = [
    () => mine(actor),
    () => detail(actor),
    () => history(actor),
    () => categories(actor),
    () => departments(actor),
    () => staffList(actor, search),
  ];
  // Ciclo determinista de 100 iteraciones, desfasado entre VUs; no crea etiquetas por identidad.
  const slot = (__ITER * 37 + (__VU - 1) * 17) % 100;
  let cumulative = 0;
  for (let i = 0; i < weights.length; i += 1) {
    cumulative += weights[i];
    if (slot < cumulative) {
      group("consulta representativa", operations[i]);
      break;
    }
  }
  sleep(pauseSeconds);
}

export function internalPage(actor, resource, traffic = "nominal", size = pageSize) {
  const priority = resource === "priority-decisions";
  const root = priority ? "/incidents/" : "/reports/";
  const id = priority ? actor.incidentId : actor.reportId;
  return request(
    actor,
    "GET",
    `${root}${id}/${resource}?pageSize=${size}`,
    root + (priority ? "{incidentId}/" : "{reportId}/") + resource,
    resource.replace(/-/g, "_"),
    (data) =>
      cursorPage(data, size, item => isUuid(item.id) &&
        (priority ? item.incidentId : item.reportId) === id && processingItem(resource, item)),
    { traffic }
  );
}
