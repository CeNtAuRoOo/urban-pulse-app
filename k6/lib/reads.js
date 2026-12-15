import exec from "k6/execution";
import { group, sleep } from "k6";
import { request } from "./http.js";
import {
  catalog,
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
  return { reporterId: fixture.data.reporter.id };
}

export function categories(actor) {
  return request(actor, "GET", "/categories", "/categories", "categories", catalog);
}

export function departments(actor) {
  return request(actor, "GET", "/departments", "/departments", "departments", (data) =>
    catalog(data, "department")
  );
}

export function mine(actor) {
  return request(actor, "GET", `/reports/mine?${pagination}`, "/reports/mine", "mine", (data) =>
    pageOf(data, page, pageSize, reportSummary)
  );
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

export function history(actor, id = actor.reportId, traffic = "nominal") {
  return request(
    actor,
    "GET",
    `/reports/${id}/history?${pagination}`,
    "/reports/{reportId}/history",
    "history",
    (data) =>
      pageOf(data, page, pageSize, (item) =>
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

export function smoke(actor, viewport, search) {
  group("lectura por rol", () => {
    profile(actor);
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

export function internalPage(actor, resource, itemCheck) {
  const priority = resource === "priority-decisions";
  const root = priority ? "/incidents/" : "/reports/";
  const id = priority ? actor.incidentId : actor.reportId;
  return request(
    actor,
    "GET",
    `${root}${id}/${resource}?${pagination}`,
    root + (priority ? "{incidentId}/" : "{reportId}/") + resource,
    resource.replace(/-/g, "_"),
    (data) =>
      pageOf(
        data,
        page,
        pageSize,
        (item) => isUuid(item.id) && (priority ? item.incidentId : item.reportId) === id && itemCheck(item)
      )
  );
}
