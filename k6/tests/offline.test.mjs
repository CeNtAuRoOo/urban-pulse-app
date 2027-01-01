import { auditResponse } from "./mock-audit.mjs";
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { offline, response, syntheticToken } from "./harness.mjs";

const { api: checks } = await offline("lib/checks.js");
const id = "42126143-821b-4dce-81ce-636b9752678e";
const owner = "11111111-1111-4111-8111-111111111111";
const staff = "22222222-2222-4222-8222-222222222222";
const date = "2026-11-10T19:10:40.166261Z";
const etag = `"sha256-${"a".repeat(64)}"`;
const newEtag = `"sha256-${"b".repeat(64)}"`;
const clone = structuredClone;
const fixture = (name) => JSON.parse(readFileSync(new URL(`../fixtures/${name}`, import.meta.url), "utf8"));
const marker = fixture("maps-incident.json");
const cluster = fixture("maps-cluster.json");
const person = { id: owner, displayName: "Informante sintético" };
const category = { id, name: "Alumbrado", description: null, active: true };
const department = { ...category, code: "TEST" };
const profile = {
  ...person,
  email: "fixture@example.test",
  emailVerified: true,
  active: true,
  createdAt: date,
  roles: ["CITIZEN"],
};
const parentId = "32126143-821b-4dce-81ce-636b9752678e";
const summary = {
  reportId: id,
  incidentId: parentId,
  title: "Aviso sintético",
  location: { coordinates: { latitude: 36.72, longitude: -4.42 } },
  status: "REPORTED",
  version: 0,
  createdAt: date,
  updatedAt: date,
};
const report = { ...summary, associatedAt: date, description: "Descripción sintética del aviso", reporter: person };
const cursor = data => ({ data, pagination: { pageSize: 20, nextCursor: null } });
const event = {
  id,
  eventType: "CREATED",
  occurredAt: date,
  summary: "Incidencia registrada.",
  actor: person,
  details: { version: "0" },
};
const review = {
  decision: "VALIDATE",
  reviewedAt: date,
  resultingStatus: "VALIDATED",
  reason: null,
  responsible: "Ayuntamiento",
};
const outcome = { reportId: id, status: "VALIDATED", informationPending: false, latestReview: review };
const page = (data) => ({
  data,
  pagination: { page: 1, pageSize: 20, totalItems: data.length, totalPages: data.length ? 1 : 0 },
});

test("Mapas: ambos ejemplos versionados, vacío, mezcla, categoría/prioridad y marcador propio", () => {
  for (const data of [
    marker,
    cluster,
    { items: [], count: 0, totalIncidents: 0 },
    { items: [...marker.items, ...cluster.items], count: 2, totalIncidents: 3 },
  ])
    assert.equal(checks.map(data), true);
  const full = clone(marker);
  Object.assign(full.items[0], {
    category: { id, name: "Alumbrado" },
    priority: "HIGH",
    coordinatePrecision: "EXACT",
    canAccessPrivateDetail: true,
  });
  assert.equal(checks.map(full, id), true);
  assert.equal(checks.map(full, owner), false);
  assert.equal(checks.map(cluster, id), false);
});

const mapMutations = {
  "categoría filtra secreto": (d) => {
    d.items[0].category = { id, name: "Alumbrado", internalSecret: "sintético" };
  },
  "categoría sin nombre": (d) => {
    d.items[0].category = { id };
  },
  "categoría con nombre no textual": (d) => {
    d.items[0].category = { id, name: {} };
  },
  "categoría sin UUID": (d) => {
    d.items[0].category = { id: "incorrecto", name: "Alumbrado" };
  },
  "categoría null explícita": (d) => {
    d.items[0].category = null;
  },
  "coordenadas con campo privado": (d) => {
    d.items[0].coordinates.privatePosition = "sintético";
  },
  "precisión privada no contractual": (d) => {
    d.items[0].coordinates.accuracyMeters = 1;
  },
  "latitud fuera de WGS84": (d) => {
    d.items[0].coordinates.latitude = 91;
  },
  "longitud no finita": (d) => {
    d.items[0].coordinates.longitude = Infinity;
  },
  "coordenadas ausentes": (d) => {
    delete d.items[0].coordinates;
  },
  "marcador filtra correo": (d) => {
    d.items[0].email = "private@example.test";
  },
  "raíz desconocida": (d) => {
    d.internal = {};
  },
  "título inseguro": (d) => {
    d.items[0].title = "Nombre real";
  },
  "estado futuro inventado": (d) => {
    d.items[0].status = "REOPENED";
  },
  "prioridad inválida": (d) => {
    d.items[0].priority = "URGENT";
  },
  "prioridad null explícita": (d) => {
    d.items[0].priority = null;
  },
  "fecha inválida": (d) => {
    d.items[0].createdAt = "2026-02-30T12:00:00Z";
  },
  "fecha no temporal": (d) => {
    d.items[0].createdAt = "mañana";
  },
  "precisión incoherente": (d) => {
    d.items[0].canAccessPrivateDetail = true;
  },
  "permiso no booleano": (d) => {
    d.items[0].canAccessPrivateDetail = "false";
  },
  "count incorrecto": (d) => {
    d.count = 2;
  },
  "total incorrecto": (d) => {
    d.totalIncidents = 0;
  },
  "total no entero": (d) => {
    d.totalIncidents = 1.5;
  },
};
for (const [label, mutate] of Object.entries(mapMutations))
  test(`Mapas rechaza ${label}`, () => {
    const data = clone(marker);
    mutate(data);
    assert.equal(checks.map(data), false);
  });
for (const [label, mutate] of Object.entries({
  "identidad en cluster": (d) => {
    d.items[0].incidentId = id;
  },
  "coordenadas anidadas privadas": (d) => {
    d.items[0].coordinates.email = "private@example.test";
  },
  "recuento menor de dos": (d) => {
    d.items[0].incidentCount = 1;
    d.totalIncidents = 1;
  },
  "recuento fraccionario": (d) => {
    d.items[0].incidentCount = 2.5;
    d.totalIncidents = 2.5;
  },
  "ID de grupo inválido": (d) => {
    d.items[0].clusterId = "incorrecto";
  },
  "campo obligatorio ausente": (d) => {
    delete d.items[0].clusterId;
  },
}))
  test(`Cluster rechaza ${label}`, () => {
    const data = clone(cluster);
    mutate(data);
    assert.equal(checks.map(data), false);
  });
test("Mapas: límite de 1000 representaciones y entradas malformadas", () => {
  const markers = Array.from({ length: 1001 }, (_, index) => {
    const incidentId = id.slice(0, -4) + String(index).padStart(4, "0");
    return { ...marker.items[0], incidentId, title: "Incidencia " + incidentId };
  });
  assert.ok(checks.map({ items: markers.slice(0, 1000), count: 1000, totalIncidents: 1000 }));
  assert.equal(checks.map({ items: markers, count: 1001, totalIncidents: 1001 }), false);
  assert.equal(checks.map({ items: [...marker.items, ...marker.items], count: 2, totalIncidents: 2 }), false);
  for (const value of [null, [], {}, { items: [null], count: 1, totalIncidents: 1 }])
    assert.equal(checks.map(value), false);
  for (const key of Object.keys(marker.items[0])) {
    const data = clone(marker);
    delete data.items[0][key];
    assert.equal(checks.map(data), false, key);
  }
});

test("El detalle municipal exige precisión exacta y el control ciudadano distingue titular y tercero", () => {
  const own = fixture("maps-owner.json");
  const third = { precision: "APPROXIMATE", detail: false };
  assert.ok(checks.map(own, id, { precision: "EXACT", detail: false }));
  assert.ok(checks.map(marker, id, third));
  assert.equal(checks.map(own, id, third), false);
  assert.equal(checks.map(own, id, { precision: "EXACT", detail: true }), false);
  for (const status of ["PENDING", "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED"]) {
    assert.ok(checks.map({ ...own, items: [{ ...own.items[0], status }] }));
  }
  for (const status of ["VALIDATED", "REPORTED", "AWAITING_INFORMATION", "REJECTED"]) {
    assert.equal(checks.map({ ...marker, items: [{ ...marker.items[0], status }] }), false);
  }
});

test("Historial: cinco eventos, detalles legítimos, actor omitido y mapas históricos vacíos", () => {
  for (const [eventType, details] of [
    ["CREATED", { version: "0" }],
    ["UPDATED", { version: "123" }],
    ["REVIEWED", { decision: "REJECT", reason: "Motivo público" }],
    ["REVIEWED", { decision: "VALIDATE" }],
    ["PRIORITY_CHANGED", { priority: "HIGH" }],
    ["INFORMATION_RESPONDED", {}],
  ]) {
    const item = { ...clone(event), eventType, details };
    delete item.actor;
    assert.equal(checks.historyItem(item, owner), true);
    assert.equal(checks.historyItem({ ...item, details: {} }, owner), true);
    if (["CREATED", "UPDATED", "INFORMATION_RESPONDED"].includes(eventType)) {
      assert.equal(checks.historyItem({ ...item, actor: person }, owner), true);
    }
  }
});
for (const [label, mutate] of Object.entries({
  "email en actor": (d) => {
    d.actor.email = "private@example.test";
  },
  "roles en actor": (d) => {
    d.actor.roles = ["ADMIN"];
  },
  "pertenencias en actor": (d) => {
    d.actor.departmentMemberships = [];
  },
  "actor sin displayName": (d) => {
    delete d.actor.displayName;
  },
  "actor municipal": (d) => {
    d.actor.id = staff;
  },
  "actor null explícito": (d) => {
    d.actor = null;
  },
  "actor en REVIEWED": (d) => {
    d.eventType = "REVIEWED";
    d.details = {};
  },
  "actor en PRIORITY_CHANGED": (d) => {
    d.eventType = "PRIORITY_CHANGED";
    d.details = {};
  },
  "details privados": (d) => {
    d.details.email = "private@example.test";
  },
  "details ausentes": (d) => {
    delete d.details;
  },
  "versión numérica": (d) => {
    d.details.version = 1;
  },
  "clave de otro evento": (d) => {
    d.details.priority = "HIGH";
  },
  "motivo interno VALIDATE": (d) => {
    delete d.actor;
    d.eventType = "REVIEWED";
    d.details = { decision: "VALIDATE", reason: "privado" };
  },
  "campo raíz privado": (d) => {
    d.internal = "privado";
  },
}))
  test(`Historial rechaza ${label}`, () => {
    const data = clone(event);
    mutate(data);
    assert.equal(checks.historyItem(data, owner), false);
  });
test("Historial con actor exige informante conocido también al leer como personal", () => {
  assert.equal(checks.historyItem(event), false);
  assert.equal(checks.historyItem(event, staff), false);
  assert.equal(checks.historyItem(event, owner), true);
});

test("Resultado público: null legítimos, tres decisiones y snapshot histórico", () => {
  assert.equal(checks.outcome({ ...outcome, latestReview: null }, id), true);
  for (const [decision, resultingStatus, reason] of [
    ["VALIDATE", "VALIDATED", null],
    ["REJECT", "REJECTED", "Motivo público"],
    ["REQUEST_INFORMATION", "AWAITING_INFORMATION", "Faltan datos"],
  ]) {
    assert.equal(
      checks.outcome({ ...outcome, latestReview: { ...review, decision, resultingStatus, reason } }, id),
      true
    );
    assert.equal(
      checks.outcome(
        { ...outcome, latestReview: { ...review, decision, resultingStatus: null, reason: null } },
        id
      ),
      true
    );
  }
});
for (const [label, mutate] of Object.entries({
  "email en revisión": (d) => {
    d.latestReview.email = "private@example.test";
  },
  "identidad municipal": (d) => {
    d.latestReview.reviewedBy = person;
  },
  "motivo privado VALIDATE": (d) => {
    d.latestReview.reason = "privado";
  },
  "snapshot fuera del enum": (d) => {
    d.latestReview.resultingStatus = "CLOSED";
  },
  "responsable personal": (d) => {
    d.latestReview.responsible = "Nombre municipal";
  },
  "fecha inválida": (d) => {
    d.latestReview.reviewedAt = "ayer";
  },
  "decisión desconocida": (d) => {
    d.latestReview.decision = "ASSIGN";
  },
  "pendencia incoherente": (d) => {
    d.informationPending = true;
  },
  "ID distinto": (d) => {
    d.reportId = owner;
  },
  "correo raíz": (d) => {
    d.email = "private@example.test";
  },
}))
  test(`Resultado público rechaza ${label}`, () => {
    const data = clone(outcome);
    mutate(data);
    assert.equal(checks.outcome(data, id), false);
  });
test("Resultado público exige todas las claves ALWAYS, incluidas las nulas", () => {
  for (const key of Object.keys(review)) {
    const data = clone(outcome);
    delete data.latestReview[key];
    assert.equal(checks.outcome(data, id), false, key);
  }
  for (const key of Object.keys(outcome)) {
    const data = clone(outcome);
    delete data[key];
    assert.equal(checks.outcome(data, id), false, key);
  }
});

test("ETag: formato SHA-256 minúsculo, cabecera sin distinguir mayúsculas", () => {
  assert.equal(checks.strongEtag(response({}, 200, { ETag: etag })), true);
  assert.equal(checks.strongEtag({ headers: { etag } }), true);
  for (const value of [
    '"cualquier-cosa"',
    '"0"',
    `W/${etag}`,
    etag.toUpperCase(),
    ` ${etag}`,
    `${etag}, ${etag}`,
    `"sha256-${"a".repeat(63)}"`,
    `"sha256-${"a".repeat(65)}"`,
    "",
    [etag],
  ]) {
    assert.equal(checks.strongEtag({ headers: { ETag: value } }), false);
  }
  for (const value of [null, {}, { headers: {} }, { headers: { ETag: etag, etag } }])
    assert.equal(checks.strongEtag(value), false);
});
test("Reporte: opcionales legítimos y proyecciones anidadas estrictas", () => {
  assert.equal(checks.reportDetail(report, id, owner), true);
  const full = {
    ...clone(report),
    category,
    assignedDepartment: { id, name: department.name, code: department.code },
    priority: "HIGH",
    resolvedAt: date,
    closedAt: date,
  };
  full.location.coordinates.accuracyMeters = 0;
  assert.equal(checks.reportDetail(full, id, owner), true);
  for (const path of [
    ["reporter"],
    ["location"],
    ["location", "coordinates"],
    ["category"],
    ["assignedDepartment"],
  ]) {
    const data = clone(full);
    let target = data;
    for (const key of path) target = target[key];
    target.email = "private@example.test";
    assert.equal(checks.reportDetail(data, id, owner), false, path.join("."));
  }
  assert.equal(checks.reportDetail({ ...report, reporter: { id: owner } }, id), false);
  assert.equal(checks.reportDetail({ ...report, category: null }, id), false);
  assert.equal(checks.reportDetail(report, id, staff), false);
  assert.equal(checks.reportSummary(summary), true);
  assert.equal(checks.reportSummary(report), false);
});
test("Páginas y catálogos: vacío legítimo, null contractual y rechazo de extras", () => {
  assert.equal(checks.pageOf(page([]), 1, 20, checks.reportSummary), true);
  assert.equal(checks.pageOf(page([summary]), 1, 20, checks.reportSummary), true);
  assert.equal(
    checks.pageOf(
      { data: [], pagination: { page: 2, pageSize: 20, totalItems: 1, totalPages: 1 } },
      2,
      20,
      checks.reportSummary
    ),
    true
  );
  assert.equal(checks.pageOf({ ...page([]), internal: true }, 1, 20, checks.reportSummary), false);
  assert.ok(checks.pageOf(page([category]), 1, 20, checks.category));
  assert.ok(checks.pageOf(page([department]), 1, 20, checks.department));
  assert.ok(checks.pageOf(page([]), 1, 20, checks.category));
  assert.equal(checks.pageOf([category], 1, 20, checks.category), false);
  assert.equal(checks.category({ ...category, email: "private@example.test" }), false);
  assert.ok(checks.cursorPage(cursor([]), 20, checks.reportSummary));
  assert.equal(checks.cursorPage(page([summary]), 20, checks.reportSummary), false);
  const partial = { data: [summary], pagination: { pageSize: 1, nextCursor: "opaque" } };
  assert.ok(checks.cursorPage(partial, 1, checks.reportSummary));
  for (const nextCursor of ["", 0, undefined, "a".repeat(385)]) {
    assert.equal(checks.cursorPage({ ...partial, pagination: { pageSize: 1, nextCursor } }, 1, checks.reportSummary), false);
  }
  assert.equal(checks.cursorPage({ ...partial, data: [] }, 1, checks.reportSummary), false);
});

test("El ejemplo del reporte derivado es el mismo que usa el servidor", () => {
  const routed = fixture("report-routed.json");
  assert.ok(checks.reportDetail(routed, routed.reportId));
  assert.equal(checks.reportDetail(routed, owner), false);
  for (const change of [
    d => delete d.assignedDepartment.code,
    d => { d.assignedDepartment.secret = "interno"; },
    d => { d.assignedDepartment.id = "x"; },
    d => { d.incidentStatus = "VALIDATED"; },
    d => { d.status = "IN_PROGRESS"; },
    d => delete d.reporter,
  ]) {
    const data = clone(routed);
    change(data);
    assert.equal(checks.reportDetail(data, routed.reportId), false);
  }
  assert.equal(checks.outcome({ ...outcome, status: "IN_PROGRESS" }, id), false);
});
test("Tramitación interna: DTO completo, nullable histórico y ASSISTED legítimo en lectura", () => {
  const rows = {
    reviews: {
      id,
      reportId: id,
      decision: "VALIDATE",
      reason: "Motivo histórico interno",
      reviewedBy: person,
      reviewedAt: date,
      resultingStatus: null,
    },
    "priority-decisions": {
      id,
      incidentId: id,
      priority: "HIGH",
      source: "ASSISTED",
      justification: "Justificación",
      decidedBy: person,
      decidedAt: date,
      departmentId: null,
    },
    "information-responses": {
      id,
      reportId: id,
      reviewId: id,
      message: "Respuesta",
      respondedBy: person,
      respondedAt: date,
    },
  };
  assert.ok(checks.processingItem("priority-decisions", { ...rows["priority-decisions"], departmentId: id }));
  assert.equal(checks.processingItem("reviews", { ...rows.reviews, resultingStatus: "IN_PROGRESS" }), false);
  for (const [resource, row] of Object.entries(rows)) {
    assert.equal(checks.processingItem(resource, row), true);
    assert.equal(checks.processingItem(resource, { ...row, extra: true }), false);
    for (const key of Object.keys(row)) {
      const data = clone(row);
      delete data[key];
      assert.equal(checks.processingItem(resource, data), false, key);
    }
  }
});
test("Duplicados: vacío, candidato exigido y reasons tipados", () => {
  const data = [{ candidateIncidentId: owner, score: 0.5, distanceMeters: 12, differenceHours: 3, nonRejectedCount: 2, reasons: ["NEARBY_LOCATION"] }];
  assert.equal(checks.duplicateCandidates(data, id, owner), true);
  assert.equal(checks.duplicateCandidates([], id), true);
  assert.equal(checks.duplicateCandidates([], id, owner), false);
  assert.equal(checks.duplicateCandidates([{ ...data[0], reasons: [{}] }], id), false);
  assert.equal(checks.duplicateCandidates([...data, ...data], id), false);
});

test("Configuración: defaults solo en ausencia; vacío se rechaza también en opcionales", async () => {
  const { api, context } = await offline("lib/config.js");
  assert.equal(api.choice("ACTOR", "CITIZEN", ["CITIZEN"]), "CITIZEN");
  assert.equal(api.uuid("CATEGORY_ID", false), undefined);
  for (const empty of ["", " "]) {
    context.__ENV.ACTOR = empty;
    assert.throws(() => api.choice("ACTOR", "CITIZEN", ["CITIZEN"]), /vacío/);
    context.__ENV.CATEGORY_ID = empty;
    assert.throws(() => api.uuid("CATEGORY_ID", false), /UUID/);
    context.__ENV.REPORT_STATUS = empty;
    assert.throws(() => api.staffQuery(), /vacío/);
  }
  for (const BASE_URL of [
    "",
    "http://localhost:8080/path",
    "https://example.test",
    "http://localhost:8080@other.test",
  ]) {
    await assert.rejects(offline("lib/config.js", { BASE_URL }));
  }
  await assert.rejects(offline("lib/config.js", { K6_ENVIRONMENT: "" }));
  await assert.rejects(offline("lib/config.js", { K6_PROJECT: "urban-pulse-app" }));
  await assert.rejects(offline("lib/config.js", { BASE_URL: "https://example.test", K6_ALLOW_REMOTE: "1",
    K6_REMOTE_ORIGIN: "https://example.test" }));
  await assert.rejects(offline("lib/config.js", { AUDIT_BASE_URL: "http://127.0.0.1:8080" }));
});
test("Perfiles: límites, flags, pesos y defaults sin opcionales", async () => {
  const { api, context } = await offline("lib/profiles.js");
  assert.equal(api.readProfile().scenario.executor, "constant-vus");
  assert.equal(
    api.readWeights("CITIZEN").reduce((sum, weight) => sum + weight, 0),
    100
  );
  context.__ENV.READ_WEIGHTS = "";
  assert.throws(() => api.readWeights("CITIZEN"), /READ_WEIGHTS/);
  delete context.__ENV.READ_WEIGHTS;
  context.__ENV.VUS = "51";
  assert.throws(() => api.readProfile(), /VUS/);
  delete context.__ENV.VUS;
  for (const kind of ["stress", "spike", "soak"]) {
    context.__ENV.READ_PROFILE = kind;
    delete context.__ENV.K6_ALLOW_HEAVY;
    assert.throws(() => api.readProfile(), /K6_ALLOW_HEAVY/);
    context.__ENV.K6_ALLOW_HEAVY = "1";
    const profile = api.readProfile();
    if (kind !== "soak") assert.equal(profile.scenario.stages.at(-1).target, 0);
    else assert.equal(profile.scenario.duration, "900s");
  }
});
test("JWT: validación local de caducidad; no se verifica firma en el doble", async () => {
  const { api, context } = await offline("lib/auth.js", { CITIZEN_TOKEN: syntheticToken(owner) });
  assert.equal(api.actor(60).subject, owner);
  context.__ENV.CITIZEN_TOKEN = syntheticToken(owner, { exp: Math.floor(Date.now() / 1000) + 100 });
  assert.throws(() => api.actor(60), /vigencia/);
  context.__ENV.CITIZEN_TOKEN = "malformado";
  assert.throws(() => api.actor(60), /malformado/);
});

test("HTTP offline: estado exacto, semántica, JSON inválido, diagnósticos y preflight separados", async () => {
  let next = response({ valid: true });
  const run = await offline("lib/http.js", {}, () => next);
  const request = (options = {}, validate = (data) => data.valid === true) =>
    run.api.request({ token: "sintético" }, "GET", "/users/me", "/users/me", "profile", validate, options);
  assert.equal(request().ok, true);
  assert.equal(run.calls[0].params.responseCallback.statuses[0], 200);
  assert.equal(run.calls[0].params.redirects, 0);
  next = response({ valid: false });
  assert.equal(request().ok, false);
  next = response({ valid: true });
  assert.equal(
    request({
      extraChecks: {
        throws: () => {
          throw new Error("sintético");
        },
      },
    }).ok,
    false
  );
  next = {
    ...response(null),
    json() {
      throw new Error("JSON inválido");
    },
  };
  assert.equal(request().ok, false);
  next = response({ status: 429, title: "Demasiadas peticiones" }, 429, {
    "Content-Type": "application/problem+json",
    "Retry-After": "5",
  });
  assert.equal(request().ok, false);
  assert.equal(run.checks.at(-1).tags.traffic, "diagnostic");
  assert.equal(run.checks.at(-1).results.every(Boolean), true);
  assert.equal(run.samples.find((s) => s.name === "unexpected_responses").tags.kind, "rate_limit");
  const nominalCount = run.samples.length;
  assert.equal(request({ traffic: "preflight" }).ok, false);
  assert.equal(run.samples.length, nominalCount);
  assert.deepEqual(
    run.samples.filter((s) => s.name === "semantic_failures").map((s) => s.value),
    [false, true, true, true, true]
  );
  assert.equal(
    run.calls.every((c) => c.params.tags.name === "GET /api/v1/users/me"),
    true
  );
});
test("Thresholds: smoke funcional estricto y load/arrival conservan p95/errores/drops", async () => {
  const { api } = await offline("lib/metrics.js");
  const smoke = api.optionsFor({}, ["detail"], {}, { smoke: true });
  assert.equal(smoke.thresholds["checks{traffic:nominal}"][0], "rate==1");
  assert.equal(smoke.thresholds["semantic_failures{traffic:nominal}"][0], "rate==0");
  assert.equal(
    Object.keys(smoke.thresholds).some((key) => key.includes("duration")),
    false
  );
  assert.equal(smoke.thresholds["http_reqs{traffic:nominal,operation:detail}"][0], "count>=1");
  const acceptance = api.optionsFor({}, ["detail"], {}, { minimum: 100 });
  assert.equal(acceptance.thresholds["http_reqs{traffic:nominal,operation:detail}"][0], "count>=100");
  assert.equal(acceptance.thresholds["http_req_failed{traffic:nominal,operation:detail}"][0], "rate<0.01");
  assert.equal(acceptance.thresholds["http_req_duration{traffic:nominal}"], undefined);
  const { api: explore } = await offline("lib/metrics.js", { P95_MS: "500", CHECK_RATE: "1" });
  const load = explore.optionsFor({}, ["mine"], { dropped_iterations: ["count==0"] });
  assert.equal(load.thresholds["checks{traffic:nominal}"][0], "rate>=1");
  assert.equal(load.thresholds["http_req_duration{traffic:nominal,operation:mine}"][0], "p(95)<500");
  assert.equal(load.thresholds["http_req_failed{traffic:nominal}"][0], "rate<0.01");
  assert.equal(load.thresholds.dropped_iterations[0], "count==0");
  assert.equal(load.systemTags.includes("url"), false);
});

test("Privacidad HTTP: no-store debe ser una directiva real, no un substring", async () => {
  let cacheControl;
  const run = await offline("lib/http.js", {}, () => response({}, 200, { "Cache-Control": cacheControl }));
  for (const value of ["no-cache, no-store, max-age=0", "NO-STORE", "private, no-store"]) {
    cacheControl = value;
    assert.equal(
      run.api.request({ token: "sintético" }, "GET", "/users/me", "/users/me", "profile", () => true).ok,
      true
    );
  }
  for (const value of ["", "x-no-store", "no-store=false", "private", "public, max-age=60"]) {
    cacheControl = value;
    assert.equal(
      run.api.request({ token: "sintético" }, "GET", "/users/me", "/users/me", "profile", () => true).ok,
      false
    );
  }
});
test("Arrival: una petición por iteración y ninguna pausa en el doble", async () => {
  const run = await offline("scenarios/arrival-rate-read.js", { CITIZEN_TOKEN: syntheticToken(owner) }, () =>
    response(cursor([]))
  );
  run.api.default();
  assert.equal(run.calls.length, 1);
  assert.equal(run.sleeps.length, 0);
  assert.equal(run.api.options.scenarios.arrival.maxVUs, 5);
  assert.equal(run.api.options.thresholds.dropped_iterations[0], "count==0");
});
test("Mapas: un VU, pausas mínimas y viewport validado antes del doble HTTP", async () => {
  const run = await offline("scenarios/map-read.js", { CITIZEN_TOKEN: syntheticToken(owner) }, () =>
    response(marker)
  );
  run.api.default();
  assert.equal(run.api.options.scenarios.map.vus, 1);
  assert.equal(run.sleeps[0], 5);
  await assert.rejects(
    offline("scenarios/map-read.js", { CITIZEN_TOKEN: syntheticToken(owner), MAP_INTERVAL_SECONDS: "1" })
  );
  await assert.rejects(
    offline("scenarios/map-read.js", { CITIZEN_TOKEN: syntheticToken(owner), MAP_ZOOM: "18" }),
    /Viewport/
  );
});
test("Smoke personal: setup propaga informante y el historial detecta actor municipal", async () => {
  let exposedActor = person;
  const run = await offline(
    "scenarios/smoke-read.js",
    { ACTOR: "OPERATOR", OPERATOR_TOKEN: syntheticToken(staff), OPERATOR_INCIDENT_ID: parentId, OPERATOR_REPORT_ID: id },
    (call) => {
      const op = call.params.tags.operation;
      if (op === "profile") return response({ ...profile, id: staff, roles: ["CITIZEN", "OPERATOR"] });
      if (op === "detail") return response(report, 200, { ETag: etag });
      if (op === "history") return response(cursor([{ ...event, actor: exposedActor }]));
      if (op === "map") return response(marker);
      if (op === "review_outcome") return response(outcome);
      if (op === "memberships" || op === "mine") return response(cursor([]));
      return response(page([]));
    }
  );
  const data = run.api.setup();
  assert.equal(data.reporterId, owner);
  run.api.default(data);
  assert.equal(
    run.samples.filter((s) => s.name === "semantic_failures").every((s) => s.value === false),
    true
  );
  exposedActor = { id: staff, displayName: "Personal sintético" };
  run.api.default(data);
  assert.equal(
    run.samples.some((s) => s.name === "semantic_failures" && s.tags.operation === "history" && s.value),
    true
  );
});
test("Escritura offline: un POST, If-Match literal del GET, historial y aborto sin retry en 412", async () => {
  const env = { CITIZEN_TOKEN: syntheticToken(owner), K6_ENABLE_WRITES: "1", RUN_ID: "offline-123" };
  // La ETag del GET difiere de la del POST y de la respuesta PATCH.
  const getEtag = `"sha256-${"c".repeat(64)}"`;
  const run = await offline("scenarios/smoke-incidents-write.js", env, (call) => {
    if (call.method === "POST")
      return response({ ...report, title: JSON.parse(call.body).title }, 201, {
        ETag: etag,
        Location: `/api/v1/reports/${id}`,
      });
    if (call.method === "PATCH")
      return response({ ...report, description: JSON.parse(call.body).description, version: 1 }, 200, {
        ETag: newEtag,
      });
    if (call.url.includes("/history"))
      return response(cursor([event, { ...event, id: parentId, eventType: "UPDATED", details: { version: "1" } }]));
    return response(report, 200, { ETag: getEtag });
  });
  run.api.default();
  assert.equal(run.calls.length, 4);
  assert.equal(run.calls.filter((c) => c.method === "POST").length, 1);
  assert.equal(run.calls.find((c) => c.method === "PATCH").params.headers["If-Match"], getEtag);
  assert.equal(
    run.samples.filter((s) => s.name === "semantic_failures").every((s) => !s.value),
    true
  );
  const conflict = await offline("scenarios/smoke-incidents-write.js", env, (call) => {
    if (call.method === "POST")
      return response({ ...report, title: JSON.parse(call.body).title }, 201, {
        ETag: etag,
        Location: `/api/v1/reports/${id}`,
      });
    if (call.method === "PATCH")
      return response({ status: 412, title: "Conflicto" }, 412, {
        "Content-Type": "application/problem+json",
      });
    return response(report, 200, { ETag: getEtag });
  });
  assert.throws(() => conflict.api.default(), /ABORT: PATCH/);
  assert.equal(conflict.calls.length, 3);
  assert.equal(conflict.calls.filter((c) => c.method === "POST").length, 1);
  assert.equal(conflict.calls[2].params.headers["If-Match"], getEtag);
  conflict.context.__ITER = 1;
  assert.throws(() => conflict.api.default(), /ABORT: Smoke/);
  assert.equal(conflict.calls.length, 3);
});
test("Escritura rechaza flags, RUN_ID vacío/inválido y acepta UUID o identificador 8..64", async () => {
  const env = { CITIZEN_TOKEN: syntheticToken(owner), K6_ENABLE_WRITES: "1", RUN_ID: "offline-123" };
  await assert.rejects(
    offline("scenarios/smoke-incidents-write.js", { ...env, K6_ENABLE_WRITES: "" }),
    /K6_ENABLE_WRITES/
  );
  for (const RUN_ID of ["", "corto", "con espacios", "x".repeat(65)])
    await assert.rejects(offline("scenarios/smoke-incidents-write.js", { ...env, RUN_ID }), /RUN_ID/);
  for (const RUN_ID of [id, "offline-123", "x".repeat(64)])
    await offline("scenarios/smoke-incidents-write.js", { ...env, RUN_ID });
});

test("Perfil: identidad propia completa, pertenencias históricas y rechazo de campos privados", () => {
  const actor = { subject: owner, role: "CITIZEN" };
  assert.equal(checks.userProfile(profile, actor), true);
  const membership = { id, department, role: "TECHNICIAN", joinedAt: date, leftAt: null };
  assert.ok(checks.membership(membership));
  assert.ok(checks.membership({ ...membership, leftAt: date }));
  assert.equal(checks.userProfile({ ...profile, departmentMemberships: [membership] }, actor), false);
  for (const invalid of [
    { ...membership, email: "private@example.test" },
    { ...membership, department: { ...department, secret: "sintético" } },
    { ...membership, role: "ADMIN" },
    { ...membership, id: null },
  ]) assert.equal(checks.membership(invalid), false);
  for (const key of Object.keys(membership)) {
    const incomplete = clone(membership);
    delete incomplete[key];
    assert.equal(checks.membership(incomplete), false);
  }
  for (const mutate of [
    (d) => {
      d.passwordHash = "sintético";
    },
    (d) => {
      d.tokenVersion = 0;
    },
    (d) => {
      delete d.email;
    },
    (d) => {
      d.roles.push("TECHNICIAN");
    },
    (d) => {
      d.roles.push("CITIZEN");
    },
    (d) => {
      d.roles.push("ADMIN");
    },
  ]) {
    const invalid = clone(profile);
    mutate(invalid);
    assert.equal(checks.userProfile(invalid, actor), false);
  }
});

test("Todos los perfiles de lectura enlazan imports; setup conserva el informante y no carga Mapas", async () => {
  for (const READ_PROFILE of ["load", "stress", "spike", "soak"]) {
    const run = await offline(
      "scenarios/read.js",
      {
        CITIZEN_TOKEN: syntheticToken(owner),
        CITIZEN_INCIDENT_ID: parentId, CITIZEN_REPORT_ID: id,
        READ_PROFILE,
        K6_ALLOW_HEAVY: "1",
        READ_WEIGHTS: "0,0,100,0,0,0",
      },
      (call) => {
        if (call.params.tags.operation === "profile") return response(profile);
        if (call.params.tags.operation === "detail") return response(report, 200, { ETag: etag });
        return response(cursor([event]));
      }
    );
    run.api.default(run.api.setup());
    assert.equal(run.calls.length, 3);
    assert.equal(run.calls[2].params.tags.operation, "history");
    assert.ok(run.calls[2].url.startsWith(`http://127.0.0.1:8081/api/v1/reports/${id}/history?`));
    assert.equal(
      run.samples.filter((s) => s.name === "semantic_failures").every((s) => !s.value),
      true
    );
    assert.equal(run.sleeps[0], 1);
  }
});

const controls = fixture("report-routed.json");
const controlUser = { ...profile, id: staff, roles: ["CITIZEN", "OPERATOR"] };
const staffEnv = {
  OPERATOR_TOKEN: syntheticToken(staff), OPERATOR_INCIDENT_ID: controls.incidentId,
  OPERATOR_REPORT_ID: controls.reportId,
};
const routedEvents = [
  ["CREATED", { version: "0" }], ["REVIEWED", { decision: "REQUEST_INFORMATION" }],
  ["INFORMATION_RESPONDED", {}], ["REVIEWED", { decision: "VALIDATE" }],
  ["PRIORITY_CHANGED", { priority: "HIGH" }],
  ["DEPARTMENT_REFERRED", { departmentId: controls.assignedDepartment.id, departmentName: "Parques" }],
].map(([eventType, details], i) => ({ id: id.slice(0, -1) + i, occurredAt: date, summary: "Hecho", eventType, details }));
const decisions = [
  { id: staff, reportId: controls.reportId, decision: "VALIDATE", reason: null, reviewedBy: person,
    reviewedAt: date, resultingStatus: "VALIDATED" },
  { id, reportId: controls.reportId, decision: "REQUEST_INFORMATION", reason: "Aclaración", reviewedBy: person,
    reviewedAt: date, resultingStatus: "AWAITING_INFORMATION" },
];
const processing = {
  reviews: decisions,
  priority_decisions: [{ id, incidentId: controls.incidentId, priority: "HIGH", source: "MANUAL",
    justification: "Calle cortada", decidedBy: person, decidedAt: date, departmentId: null }],
  information_responses: [{ id, reportId: controls.reportId, reviewId: id, message: "Respuesta",
    respondedBy: person, respondedAt: date }],
};
function internal(stub = {}) {
  const values = { profile: controlUser, detail: controls, history: cursor(routedEvents),
    review_outcome: { ...outcome, reportId: controls.reportId }, ...stub };
  return offline("scenarios/staff-read.js", staffEnv, call => {
    const op = call.params.tags.operation;
    return response(values[op] ?? cursor(processing[op]), 200, { ETag: etag });
  });
}

test("Tramitación de 401 con dos decisiones, respuesta vinculada y prioridad alta", async () => {
  const run = await internal();
  run.api.setup();
  assert.equal(run.calls.length, 6);
  assert.ok(run.calls.every(call => call.method === "GET" && call.params.tags.traffic === "preflight"));
  assert.equal(run.samples.length, 0);
  run.api.default();
  assert.equal(run.samples.length, 4);
  assert.ok(run.samples.every(sample => !sample.value));
  for (const stub of [
    { reviews: cursor([]) }, { priority_decisions: cursor([]) }, { information_responses: cursor([]) },
    { information_responses: cursor([{ ...processing.information_responses[0], reviewId: staff }]) },
    { detail: { ...controls, assignedDepartment: { ...controls.assignedDepartment, id: staff } } },
    { history: cursor(routedEvents.filter(e => e.eventType !== "DEPARTMENT_REFERRED")) },
  ]) {
    const invalid = await internal(stub);
    assert.throws(() => invalid.api.setup(), /ABORT/);
    assert.equal(invalid.samples.length, 0);
  }
});

test("403 corregido admite entrega diferida del segundo hecho y falla si nunca llega", async () => {
  const { api: ids } = await offline("lib/fixtures.js");
  const actor = { role: "CITIZEN", subject: ids.reportId("001"), reportId: ids.corrected, incidentId: ids.incidentId("403") };
  for (const delay of [2, 31]) {
    let calls = 0;
    const run = await offline("lib/reads.js", {}, call => {
      if (call.params.tags.operation === "profile") return response({ ...profile, id: actor.subject });
      const reporter = { ...person, id: actor.subject };
      if (call.params.tags.operation === "detail") return response({ ...report, reporter,
        reportId: actor.reportId, incidentId: actor.incidentId, version: 1 }, 200, { ETag: etag });
      return response(cursor([{ ...event, actor: reporter }, ...(++calls > delay
        ? [{ ...event, id: staff, eventType: "UPDATED", actor: reporter, details: { version: "1" } }] : [])]));
    });
    if (delay === 2) assert.equal(run.api.preflight(actor, true).reporterId, actor.subject);
    else assert.throws(() => run.api.preflight(actor, true), /hechos/);
    assert.equal(calls, Math.min(30, delay + 1));
    assert.equal(run.samples.length, 0);
  }
});

test("El escenario de duplicados exige un expediente independiente", async () => {
  const env = { ...staffEnv, OPERATOR_REPORT_ID: id, OPERATOR_INCIDENT_ID: parentId,
    STAFF_FLOW: "duplicates", DUPLICATE_CANDIDATE_ID: owner };
  for (const candidate of [owner, parentId, null]) {
    const run = await offline("scenarios/staff-read.js", env, call => {
      if (call.params.tags.operation === "profile") return response(controlUser);
      if (call.params.tags.operation === "detail") return response(report, 200, { ETag: etag });
      return response(candidate ? [{ candidateIncidentId: candidate, score: 0.5, distanceMeters: 12, differenceHours: 3,
        nonRejectedCount: 2, reasons: ["NEARBY_LOCATION"] }] : []);
    });
    if (candidate === owner) {
      run.api.setup();
      run.api.default();
      assert.equal(run.calls.length, 4);
      assert.equal(run.samples.length, 1);
      assert.equal(run.samples[0].value, false);
    } else assert.throws(() => run.api.setup(), /independiente/);
  }
});

test("Escritura: preflight de categoría y aborto tras alta inválida sin reintentar", async () => {
  const env = {
    CITIZEN_TOKEN: syntheticToken(owner),
    K6_ENABLE_WRITES: "1",
    RUN_ID: "offline-123",
    CATEGORY_ID: id,
  };
  let active = false;
  const run = await offline("scenarios/smoke-incidents-write.js", env, (call) => {
    if (call.params.tags.operation === "profile") return response(profile);
    if (call.params.tags.operation === "category_fixture") return response({ ...category, active });
    return response({ ...report, title: JSON.parse(call.body).title }, 201, {
      ETag: '"obsoleta"',
      Location: `/api/v1/reports/${id}`,
    });
  });
  assert.throws(() => run.api.setup(), /ABORT: CATEGORY_ID/);
  assert.equal(
    run.calls.every((call) => call.method === "GET"),
    true
  );
  active = true;
  run.api.setup();
  assert.throws(() => run.api.default(), /ABORT: Alta/);
  assert.equal(run.calls.filter((call) => call.method === "POST").length, 1);
  assert.equal(
    run.calls.some((call) => call.method === "PATCH"),
    false
  );
});

test("AUDITOR es global y no puede hacerse pasar por el perfil ciudadano de control", () => {
  const data = { ...profile, roles: ["CITIZEN", "AUDITOR"] };
  assert.ok(checks.userProfile(data, {subject: owner, role: "AUDITOR"}));
  assert.equal(checks.userProfile(data, {subject: owner, role: "CITIZEN"}), false);
});

test("Historial de reporte: estados y derivaciones sin identidad del personal ni datos internos", () => {
  for (const eventType of ["DEPARTMENT_REFERRED", "DEPARTMENT_TRANSFERRED", "WORK_ASSIGNED", "IN_PROGRESS",
    "ASSIGNED_TO_DEPARTMENT", "RESOLVED", "REOPENED", "CLOSED"]) {
    const details = eventType.startsWith("DEPARTMENT_") ? {departmentId: id, departmentName: "Obras"} : {};
    const item = {id, occurredAt: date, summary: "Hecho público", eventType, details};
    assert.ok(checks.historyItem(item, owner));
    assert.equal(checks.historyItem({...item, actor: person}, owner), false);
    assert.equal(checks.historyItem({...item, details: {...details, reason: "nota"}}, owner), false);
  }
});

test("El origen de auditoría no admite redirección del Bearer a terceros", async () => {
  for (const AUDIT_BASE_URL of ["http://externo.test:8081", "http://localhost:8081@externo.test", "http://localhost:0"])
    await assert.rejects(offline("lib/config.js", { AUDIT_BASE_URL }), /AUDIT_BASE_URL/);
});

test("Auditoría solo marca completado tras comprobar las respuestas, el 404 y los dos 403", async () => {
  for (const fault of ["json", "empty", "token", "detail", null]) {
    const run = await offline("scenarios/smoke-audit.js", {}, call => auditResponse(fault, call));
    if (fault) {
      assert.throws(() => run.api.default(), /FAIL/);
      assert.ok(run.checks.some(c => c.results.includes(false)));
    } else {
      run.api.default();
      assert.equal(run.calls.length, 16);
      assert.deepEqual(run.calls.map(call => call.params.responseCallback.statuses[0]).filter(s => s >= 400),
        [404, 403, 403]);
    }
    assert.ok(!run.api.options.systemTags.includes("url"));
    assert.ok(run.calls.every(({ params: { tags } }) => tags.name === tags.operation &&
      /^[a-z_]+$/.test(tags.operation) && tags.traffic === "nominal"));
    assert.ok(run.checks.every(check => check.tags.traffic === "nominal"));
    assert.equal(run.samples.filter(s => s.name === "audit_completed" && s.value === 1).length, fault ? 0 : 1);
  }
});

test("El panel separa las fases, conserva los filtros y detecta cambios de contenido", async () => {
  let total = 9999;
  const run = await offline("scenarios/dashboard.js", staffEnv, call => {
    if (call.params.tags.operation === "profile") return response(controlUser);
    const cold = call.params.tags.operation === "cold";
    const group = [cold ? { key: null, name: null, other: false, count: total }
      : { count: total, name: null, key: null, other: false }];
    const dimensions = { byStatus: group, byPriority: group, byDepartment: group, byCategory: group };
    return response(cold ? { calculatedAt: date, total, ...dimensions }
      : { ...dimensions, total, calculatedAt: "2026-11-11T19:10:40Z" });
  });
  run.api.setup();
  for (let i = 0; i < 324; i++) {
    run.context.__ITER = i;
    run.api.default();
  }
  assert.equal(run.samples.length, 324);
  assert.ok(run.samples.every(sample => !sample.value));
  for (const [phase, count] of [["cold", 4], ["warmup", 20], ["statistics", 300]]) {
    const calls = run.calls.filter(call => call.params.tags.operation === phase);
    assert.equal(calls.length, count);
    assert.equal(new Set(calls.map(call => call.url)).size, 4);
    assert.ok(calls.every(call => call.params.tags.name === "GET /api/v1/analytics/statistics"));
  }
  total--;
  run.context.__ITER = 25;
  run.api.default();
  assert.ok(run.samples.at(-1).value);
});
