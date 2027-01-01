// Integración HTTP y correo con servicios reales y cuentas sintéticas.
const assert = require("node:assert/strict");
const { secret, checkLab, emailCode, pause } = require("./test-lab.cjs");
const { request, ApiError } = require("../src/services/http.ts");
const { newReport, reportFields, updateReport } = require("../src/features/reports/report-form.ts");
const { loadIdentity } = require("../src/services/identity.ts");
const stamp = Date.now();
// La máquina de Docker y el navegador pueden tener relojes ligeramente desfasados.
const upperBound = () => new Date(Date.now() + 60000).toISOString();
let checks = 0;
const ok = (label) => {
  checks++;
  console.log(`OK ${checks}: ${label}`);
};
const login = async (email) =>
  (await request("/auth/login", { method: "POST", body: { email, password: secret } })).data;
const client = (token) => (route, options) => request(route, options, token.accessToken);
const fails = async (work, status) => {
  await assert.rejects(work, (error) => error instanceof ApiError && error.status === status);
};

// El laboratorio publica exclusivamente los 25 puntos de demo. Las consultas meteorológicas
// globales o con fechas deben resolverse sin descargar observaciones ni requerir una clave.
async function checkContextSources(reader) {
  const get = async (path, query) => (await reader(path, { service: "context", query })).data;
  const datasets = await get("/datasets");
  assert.deepEqual(datasets.data.map((item) => item.id), ["demo"]);
  const demo = await get("/datasets/demo");
  assert.equal(demo.version, datasets.data[0].version);
  assert.equal(demo.itemCount, 25);
  assert.equal(demo.kind, "asset");
  for (const path of ["/neighborhoods", "/districts"]) {
    assert.deepEqual((await get(path)).data, []);
  }
  const point = { latitude: 36.7213, longitude: -4.4214 };
  assert.deepEqual(await get("/areas/lookup", point), { neighborhood: null, district: null });
  const stations = await get("/weather/stations");
  const station = stations.data.find((item) => item.id === "6155A");
  assert.ok(station);
  const date = "2026-01-01T00:00:00Z";
  for (const query of [{}, { stationId: station.id, from: date }, { stationId: station.id, to: date }]) {
    const history = await get("/weather/observations", query);
    assert.deepEqual(history.data, []);
    assert.equal(history.fallback, false);
    assert.equal(history.syncedAt, query.stationId ? station.syncedAt : null);
  }
  ok("Conjunto publicado, áreas sin coincidencia, estaciones e histórico sin proveedor");
}

async function checkDashboard(operator, admin, technician, citizen) {
  const overview = "/analytics/statistics";
  const list = "/analytics/incidents";
  const area = { scope: "operational", zoom: 8, minLat: 36, maxLat: 38, minLon: -6, maxLon: -3 };
  await fails(request(overview), 401);
  for (const path of [overview, list, "/map/incidents"]) {
    await fails(citizen(path, { query: path === "/map/incidents" ? area : {} }), 403);
  }
  const global = (await operator(overview)).data;
  assert.ok(global.total > 9000);
  assert.equal((await admin(overview)).data.total, global.total);
  for (const reader of [operator, technician]) {
    for (const query of [{}, { status: "IN_PROGRESS", priority: "HIGH" }]) {
      const { data: stats } = await reader(overview, { query });
      const { data: page } = await reader(list, { query: { ...query, pageSize: 5 } });
      const { data: map } = await reader("/map/incidents", { query: { ...area, ...query } });
      assert.equal(stats.total, page.pagination.totalItems);
      assert.equal(page.data.length, Math.min(5, stats.total));
      assert.ok(map.totalIncidents <= stats.total);
      assert.ok(map.items.every((m) => m.type === "CLUSTER" || m.canAccessPrivateDetail));
      assert.ok(Number.isFinite(Date.parse(stats.calculatedAt)));
      if (reader === technician) assert.ok(stats.total < global.total);
      for (const dim of [stats.byStatus, stats.byPriority, stats.byCategory, stats.byDepartment]) {
        assert.equal(
          dim.reduce((sum, item) => sum + item.count, 0),
          stats.total
        );
      }
    }
  }
  await fails(operator(overview, { query: { from: "2026-03-01" } }), 400);
  ok("Ámbitos, distribuciones, filtros y límites del panel municipal");
}

async function main() {
  checkLab();
  const citizen = await login("demo.citizen@urbanpulse.test");
  const admin = await login("demo.admin@urbanpulse.test");
  const operator = await login("demo.operator@urbanpulse.test");
  const technician = await login("demo.technician@urbanpulse.test");
  const other = await login("demo.other@urbanpulse.test");
  const c = client(citizen),
    a = client(admin),
    o = client(operator),
    t = client(technician),
    stranger = client(other);
  assert(citizen.user.emailVerified);
  assert(!technician.user.roles.includes("OPERATOR"));
  assert.ok((await loadIdentity(t)).memberships.some((m) => m.role === "TECHNICIAN"));
  assert.equal(technician.user.departmentMemberships, undefined);
  await fails(c("/users"), 403);
  await fails(c("/reports"), 403);
  await fails(t("/reports"), 403);
  assert.equal((await o("/reports")).status, 200);
  ok("Login y permisos globales frente a adscripciones departamentales");
  await checkDashboard(o, a, t, c);
  const context = { service: "context" };
  const assets = "/urban-assets";
  await fails(request(assets, context), 401);
  await fails(request(assets, context, "invalid"), 401);
  const first = (await c(assets, { ...context, query: { type: "demo", pageSize: 1 } })).data;
  assert.equal(first.data.length, 1);
  assert.match(first.data[0].geom, /^POINT\(/);
  const assetPath = assets + "/" + first.data[0].id;
  assert.deepEqual((await t(assetPath, context)).data, first.data[0]);
  await fails(c(assets), 404);
  await fails(c(assetPath), 404);
  const next = { ...context, query: { type: "demo", pageSize: 1, cursor: first.pagination.nextCursor } };
  await fails(a(assets, next), 400);
  assert.ok((await c(assets, next)).data.data[0].id > first.data[0].id);
  await fails(c(assets, { ...context, query: { latitude: 36.72 } }), 400);
  const nearby = await c(assets, {
    ...context,
    query: { latitude: 36.7213, longitude: -4.4214, radiusMeters: 500, type: "demo" },
  });
  assert.equal(nearby.data.data.length, 25);
  assert.equal(nearby.data.hasMore, false);
  ok("Contexto, autorización por cuenta, ficha, cursor y proximidad");
  await checkContextSources(c);
  const preflight = await fetch(
    `${process.env.EXPO_PUBLIC_API_URL}/api/v1/reports/019a0000-0000-7000-8000-000000000001`,
    {
      method: "OPTIONS",
      headers: {
        Origin: "http://localhost:8888",
        "Access-Control-Request-Method": "PATCH",
        "Access-Control-Request-Headers": "authorization,content-type,if-match",
      },
    }
  );
  assert.equal(preflight.status, 200);
  assert.equal(preflight.headers.get("Access-Control-Allow-Origin"), "http://localhost:8888");
  assert.match(preflight.headers.get("Access-Control-Allow-Headers"), /if-match/i);
  ok("Preflight CORS de PATCH con If-Match");
  const category = await a("/categories", {
    method: "POST",
    body: { name: `Prueba ${stamp}`, description: "Creada por integración", active: true },
  });
  assert.equal(category.status, 201);
  assert.equal((await c(`/categories/${category.data.id}`)).status, 200);
  assert.equal(
    (await a(`/categories/${category.data.id}`, { method: "PATCH", body: { description: "" } })).data
      .description,
    ""
  );
  await fails(c("/categories", { method: "POST", body: { name: "Sin permiso" } }), 403);
  ok("Alta, consulta y PATCH de categorías");
  const department = await a("/departments", {
    method: "POST",
    body: { name: `Departamento ${stamp}`, code: `T${stamp}`, active: true },
  });
  assert.equal(department.status, 201);
  assert.equal((await c(`/departments/${department.data.id}`)).status, 200);
  assert.equal(
    (await a(`/departments/${department.data.id}`, { method: "PATCH", body: { description: "Actualizado" } }))
      .status,
    200
  );
  ok("Alta, consulta y PATCH de departamentos");
  const fields = {
    ...reportFields(),
    title: "Farola de prueba 😀",
    description: "Aviso real de integración local.",
    position: { latitude: "36.7213", longitude: "-4.4214", accuracy: "3" },
    categoryId: category.data.id,
  };
  const created = await c("/reports", { method: "POST", body: newReport(fields) });
  assert.equal(created.status, 201);
  assert.match(created.etag, /^"[^"]+"$/);
  assert(created.location);
  const route = `/reports/${created.data.reportId}`;
  assert(
    (await c("/reports/mine", { query: { pageSize: 100 } })).data.data.some(
      (item) => item.reportId === created.data.reportId
    )
  );
  assert(
    (
      await o("/reports", {
        query: {
          status: "REPORTED",
          createdFrom: new Date(stamp - 60000).toISOString(),
          createdTo: upperBound(),
          page: 1,
          pageSize: 100,
        },
      })
    ).data.data.some((item) => item.reportId === created.data.reportId)
  );
  const detail = await c(route);
  assert.equal(detail.etag, created.etag);
  await fails(stranger(route), 404);
  await fails(c(route, { method: "PATCH", body: { title: "Sin cabecera" } }), 428);
  ok("Alta, listados, filtros, detalle autorizado, ETag y 428");
  const updated = await c(route, {
    method: "PATCH",
    etag: detail.etag,
    body: updateReport({ ...reportFields(detail.data), title: "Farola corregida 😀" }, detail.data, true),
  });
  assert.equal(updated.data.category.id, category.data.id);
  assert.notEqual(updated.etag, detail.etag);
  await fails(c(route, { method: "PATCH", etag: detail.etag, body: { title: "No sobrescribir" } }), 412);
  const afterConflict = await c(route);
  assert.equal(afterConflict.data.title, "Farola corregida 😀");
  assert.equal(afterConflict.etag, updated.etag);
  ok("PATCH real con ETag opaca y 412 sin sobrescritura");
  const removed = await c(route, { method: "PATCH", etag: updated.etag, body: { categoryId: null } });
  assert.equal(removed.data.category, undefined);
  const historyPage = (cursor) => c(route + "/history", { service: "audit", query: { cursor, pageSize: 1 } });
  let events = [];
  for (let attempt = 0; attempt < 30; attempt++) {
    events = [];
    let cursor;
    do {
      const history = await historyPage(cursor);
      events.push(...history.data.data.map((event) => event.eventType));
      cursor = history.data.pagination.nextCursor;
    } while (cursor && events.length <= 3);
    if (events.length >= 3) break;
    await pause(500);
  }
  assert.deepEqual(events, ["CREATED", "UPDATED", "UPDATED"]);
  await fails(stranger(route + "/history", { service: "audit" }), 404);
  await fails(c("/audit-events", { service: "audit" }), 403);
  const auditor = client(await login("demo.auditor@urbanpulse.test"));
  const query = { reportId: created.data.reportId };
  const page = await auditor("/audit-events", { service: "audit", query: { ...query, pageSize: 1 } });
  assert.ok(page.data.pagination.nextCursor);
  const event = page.data.data[0];
  const entry = await auditor("/audit-events/" + event.id, { service: "audit" });
  assert.equal(entry.data.reportId, created.data.reportId);
  const stats = await a("/audit-statistics", {
    service: "audit",
    query: { ...query, fromDate: new Date(stamp - 60000).toISOString(), toDate: upperBound() },
  });
  assert.ok(stats.data.totalEvents >= 3);
  ok("Desclasificación, historial por cursor, permisos, eventos y estadísticas del segundo origen");
  await a(`/categories/${category.data.id}`, { method: "PATCH", body: { active: false } });
  await fails(c(route, { method: "PATCH", etag: removed.etag, body: { categoryId: category.data.id } }), 422);
  ok("Rechazo de reclasificación a categoría inactiva");
  const profile = await c("/users/me");
  assert.equal(
    (await c("/users/me", { method: "PATCH", body: { displayName: profile.data.displayName } })).status,
    200
  );
  assert.equal(
    (await a("/users", { query: { page: 1, pageSize: 2, role: "CITIZEN", active: true } })).data.data.length,
    2
  );
  assert.equal((await a(`/users/${other.user.id}`)).status, 200);
  ok("Perfil y consulta administrativa de usuarios");
  const invitedEmail = `flow.${stamp}@urbanpulse.test`;
  const registered = (
    await request("/auth/register", {
      method: "POST",
      body: { displayName: "Registro de integración", email: invitedEmail, password: secret },
    })
  ).data;
  const pending = client(registered);
  assert.equal(registered.user.emailVerified, false);
  await fails(pending("/users/me"), 403);
  await fails(pending(assets, context), 403);
  await fails(pending("/reports/mine"), 403);
  const verificationCode = await emailCode(invitedEmail, "verify");
  const confirmed = await pending("/auth/email-verifications/confirm", {
    method: "POST",
    body: { code: verificationCode },
  });
  assert.equal(confirmed.status, 204);
  assert.equal(confirmed.data, undefined);
  assert.equal((await pending("/users/me")).data.emailVerified, true);
  assert.equal((await pending(assets, context)).status, 200);
  ok("Registro y verificación real por Mailpit con el mismo JWT");
  const invite = await a("/staff-invitations", {
    method: "POST",
    body: { email: invitedEmail, role: "OPERATOR" },
  });
  assert.equal(invite.status, 201);
  assert.equal(invite.data.invitationCode, undefined);
  assert.equal((await a(`/staff-invitations/${invite.data.id}`)).data.status, "ACTIVE");
  assert.equal(
    (
      await a("/staff-invitations", {
        query: { status: "ACTIVE", role: "OPERATOR", email: invitedEmail, page: 1, pageSize: 20 },
      })
    ).data.data.length,
    1
  );
  const invitationCode = await emailCode(invitedEmail, "invite");
  assert.equal(
    (await pending("/users/me/staff-invitation-redemptions", { method: "POST", body: { invitationCode } }))
      .status,
    200
  );
  assert((await pending("/users/me")).data.roles.includes("OPERATOR"));
  ok("Invitación global, metadatos, filtros, correo y canje real");
  const departmental = await a("/staff-invitations", {
    method: "POST",
    body: { email: invitedEmail, role: "TECHNICIAN", departmentId: department.data.id },
  });
  assert.equal(
    (await a("/staff-invitations", { query: { departmentId: department.data.id } })).data.data.length,
    1
  );
  assert.equal(
    (await a(`/staff-invitations/${departmental.data.id}/revocations`, { method: "POST" })).status,
    204
  );
  await fails(a(`/staff-invitations/${departmental.data.id}/revocations`, { method: "POST" }), 409);
  await a(`/departments/${department.data.id}`, { method: "PATCH", body: { active: false } });
  await fails(
    a("/staff-invitations", {
      method: "POST",
      body: { email: invitedEmail, role: "TECHNICIAN", departmentId: department.data.id },
    }),
    422
  );
  ok("Invitación departamental, revocación, 409 y departamento inactivo");
  assert.equal(
    (
      await pending("/users/me/password-changes", {
        method: "POST",
        body: { currentPassword: secret, newPassword: `${secret}x` },
      })
    ).status,
    204
  );
  await fails(pending("/users/me"), 401);
  await fails(pending(assets, context), 401);
  const active = client(
    (await request("/auth/login", { method: "POST", body: { email: invitedEmail, password: secret + "x" } }))
      .data
  );
  const userPath = "/users/" + registered.user.id;
  await a(userPath, { method: "PATCH", body: { active: false } });
  await fails(active("/users/me"), 401);
  await fails(active(assets, context), 401);
  await a(userPath, { method: "PATCH", body: { active: true } });
  await fails(active("/users/me"), 401);
  await fails(active(assets, context), 401);
  ok("El cambio de contraseña y la desactivación revocan las credenciales anteriores");
  console.log(
    `Integración completada: ${checks} grupos de comprobaciones reales. Sin tokens ni códigos en salida.`
  );
}
main().catch((error) => {
  console.error(
    error instanceof ApiError ? `HTTP ${error.status} ${error.code}` : error.message.slice(0, 240),
    error.stack?.split("\n").find((line) => line.includes("integration.cjs"))
  );
  process.exitCode = 1;
});
