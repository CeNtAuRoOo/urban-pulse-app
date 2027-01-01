// Solo dobles de prueba. Se intercepta el tráfico de las tres API. No hay servidor de almacenamiento.
const assert = require("node:assert/strict");
const { suite } = require("./browser-tools.cjs");
const { web } = require("./test-lab.cjs");
const id = (n) => "01230000-0000-7000-8000-" + String(n).padStart(12, "0");
const createdAt = "2026-03-01T10:00:00Z";
const department = { id: id(2), name: "Unidad de prueba", code: "D1", active: true, description: null };
const category = { id: id(3), name: "Categoría de prueba", active: true, description: null };
const user = {
  id: id(1),
  displayName: "Responsable de prueba",
  email: "staff@example.test",
  roles: ["CITIZEN", "ADMIN"],
  active: true,
  emailVerified: true,
  createdAt,
};
const coords = { latitude: 36.71, longitude: -4.41 };
const reportPath = "/reports/" + id(4);
const casePath = "/incidents/" + id(5);
const jobPath = casePath + "/assignments/" + id(6);
const images = reportPath + "/attachments";
const workImages = jobPath + "/attachments";
const pagination = { page: 1, pageSize: 20, totalItems: 1, totalPages: 1 };
const cursor = { pageSize: 20, nextCursor: null };
const png = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aD1sAAAAASUVORK5CYII=",
  "base64"
);
const headers = {
  "access-control-allow-origin": web,
  "access-control-expose-headers": "ETag, Retry-After",
  "access-control-allow-headers": "authorization,content-type,if-match",
  "access-control-allow-methods": "GET,POST,DELETE,PATCH,PUT,OPTIONS",
};

async function fixture(open, tech = false) {
  const app = await open();
  const { page } = app;
  const report = {
    reportId: id(4),
    incidentId: id(5),
    title: "Tapa de registro",
    description: "La tapa está rota.",
    reporter: { id: id(40), displayName: "Informante de prueba" },
    status: tech ? "VALIDATED" : "REPORTED",
    location: { coordinates: coords },
    version: 1,
    category,
    createdAt,
    associatedAt: createdAt,
    updatedAt: createdAt,
    validatedReportCount: tech ? 1 : 0,
    incidentVersion: 8,
    incidentStatus: tech ? "IN_PROGRESS" : "PENDING",
  };
  const job = {
    id: id(6),
    incidentId: id(5),
    departmentMembershipId: id(7),
    accepted: true,
    assignedAt: createdAt,
    acceptedAt: createdAt,
  };
  const incident = {
    incidentId: id(5),
    title: "Incidencia " + id(5),
    status: report.incidentStatus,
    validatedReportCount: report.validatedReportCount,
    version: 8,
    createdAt,
    updatedAt: createdAt,
    category,
    location: { coordinates: coords },
    ...(tech
      ? { priority: "MEDIUM", assignedDepartment: department, currentAssignment: job }
      : { reportCount: 1 }),
  };
  const state = {
    writes: [],
    missed: [],
    photos: [],
    uncertain: false,
    revoked: false,
    historyUnavailable: false,
    identityUnavailable: false,
    citizenOnly: tech,
    readUnavailable: false,
    mapLimit: false,
    mapLimited: false,
    mapReads: 0,
  };
  await page.addInitScript(() => {
    if (window !== window.top) return;
    sessionStorage.setItem(
      "urbanpulse.session.v1",
      JSON.stringify({ accessToken: "isolated", expiresAt: Date.now() + 600000 })
    );
    const create = URL.createObjectURL.bind(URL),
      release = URL.revokeObjectURL.bind(URL);
    const files = new Set();
    window.releasedFiles = 0;
    URL.createObjectURL = (blob) => {
      const url = create(blob);
      if (blob instanceof File) files.add(url);
      return url;
    };
    URL.revokeObjectURL = (url) => {
      if (files.delete(url)) window.releasedFiles++;
      release(url);
    };
  });
  await page.route(/^http:\/\/localhost:808[013]\/api\/v1\//, async (route) => {
    const req = route.request(),
      url = new URL(req.url()),
      path = url.pathname.slice(7),
      method = req.method();
    const send = (status, json, extra = {}) =>
      route.fulfill({ status, headers: { ...headers, ...extra }, ...(json === undefined ? {} : { json }) });
    if (method === "OPTIONS") return send(204);
    if (req.headers().authorization !== "Bearer isolated") {
      state.missed.push("Autorización");
      return send(401, { code: "UNAUTHORIZED" });
    }
    if (state.expired) return send(401, { code: "UNAUTHORIZED" });
    if (url.port === "8081" && path === reportPath + "/history") {
      if (state.auditDenied) return send(401, { code: "UNAUTHORIZED" });
      return state.historyUnavailable
        ? send(503, { code: "AUTHORIZATION_CHANGED" })
        : send(200, { data: [], pagination: cursor });
    }
    if (url.port === "8083") {
      if (path === "/urban-assets" || path === "/urban-assets/5") {
        const near = url.searchParams.has("radiusMeters");
        if (near && (url.searchParams.has("cursor") || url.searchParams.has("pageSize")))
          state.missed.push("Paginación espacial incorrecta");
        const item = {
          id: 5,
          sourceTable: "equipamiento",
          name: "Fuente del parque",
          category: "Fuente",
          description: "Acceso por la entrada norte.",
          address: null,
          phone: null,
          email: null,
          url: null,
          geom: "POINT(372400 4064400)",
        };
        if (path === "/urban-assets/5" && state.contextUnavailable)
          return send(503, { code: "SERVICE_UNAVAILABLE" });
        if (path === "/urban-assets/5") return send(200, item);
        return send(200, { data: [item], ...(near ? { hasMore: false } : { pagination: cursor }) });
      }
    }
    if (url.port === "8080") {
      if (method !== "GET") state.writes.push({ path, method, etag: req.headers()["if-match"] });
      if (path === "/users/me") {
        if (state.identityUnavailable) return send(503, { code: "UNAVAILABLE" });
        return send(200, state.citizenOnly ? { ...user, roles: ["CITIZEN"] } : user);
      }
      if (path === "/users/me/department-memberships")
        return send(200, {
          data: tech
            ? [{ id: id(7), department, role: "TECHNICIAN", joinedAt: createdAt, leftAt: null }]
            : [],
          pagination: cursor,
        });
      if (path === "/categories") return send(200, { data: [category], pagination });
      if (path === "/reports/mine") {
        if (url.searchParams.has("cursor")) return send(400, { code: "INVALID_CURSOR" });
        if (state.more)
          return send(200, { data: [report], pagination: { pageSize: 20, nextCursor: "fin+1/=" } });
        return send(200, { data: [], pagination: cursor });
      }
      if (state.readUnavailable && method === "GET" && (path === reportPath || path === casePath))
        return send(503, { code: "UNAVAILABLE" });
      if (path === reportPath && method === "GET")
        return send(200, report, { ETag: '"rev-' + report.version + '"' });
      if (path === reportPath && method === "PATCH") {
        report.version++;
        report.description = "Nueva descripción del servidor.";
        return send(412, { code: "PRECONDITION_FAILED" });
      }
      if (path === reportPath + "/review-outcome")
        return send(200, {
          reportId: report.reportId,
          status: report.status,
          informationPending: false,
          latestReview: null,
        });
      if (path === reportPath + "/reviews" && method === "POST") {
        state.writes.at(-1).version = req.postDataJSON().expectedReportVersion;
        report.version++;
        return send(409, { code: "PROCESSING_VERSION_MISMATCH" });
      }
      if (path === casePath + "/status-changes" && method === "POST")
        return send(503, { code: "UNAVAILABLE" });
      if (path === casePath)
        return state.revoked ? send(404, { code: "INCIDENT_NOT_FOUND" }) : send(200, incident);
      if (path === casePath + "/reports") return send(200, { data: [report], pagination });
      if (path === jobPath)
        return send(200, {
          ...job,
          reason: "Señalizar la acera.",
          departmentId: department.id,
          assignedBy: id(8),
          teamId: null,
          acceptedBy: user.id,
          endedAt: null,
          endedBy: null,
          outcome: null,
          endReason: null,
        });
      if (path === casePath + "/comments")
        return state.revoked
          ? send(404, { code: "INCIDENT_NOT_FOUND" })
          : send(200, { data: [], pagination: cursor });
      const collection = tech ? workImages : images;
      if (path === collection && method === "GET") return send(200, state.photos);
      if (path === collection && method === "POST") {
        const body = req.postDataBuffer()?.toString("latin1");
        if (
          !req.headers()["content-type"]?.startsWith("multipart/form-data; boundary=") ||
          !body?.includes('name="file"') ||
          !body?.includes('name="description"')
        )
          state.missed.push("Multipart incorrecto");
        if (state.uncertain) return send(503, { code: "PHOTO_PUT_UNKNOWN" });
        const photo = {
          id: id(9),
          uploadedBy: user.id,
          contentType: "image/png",
          createdAt,
          sizeBytes: png.length,
          description: "Prueba de imagen",
          ...(tech
            ? { assignmentId: job.id, fileName: "tecnica.png" }
            : { reportId: report.reportId, originalFilename: "ciudadana.png" }),
        };
        state.photos.push(photo);
        return send(201, photo);
      }
      if (path === collection + "/" + id(9)) {
        if (method === "DELETE") {
          state.photos = [];
          return send(204);
        }
        return send(200, state.photos[0]);
      }
      if (path === collection + "/" + id(9) + "/content")
        return route.fulfill({
          status: 200,
          body: png,
          headers: { ...headers, "content-type": "image/png" },
        });
      if (path === "/analytics/statistics") {
        if (state.dashboardError) return send(state.dashboardError, { code: "UNAVAILABLE" });
        return send(200, {
          total: 0,
          active: 0,
          urgentActive: 0,
          resolutionSample: 0,
          meanResolutionHours: null,
          calculatedAt: createdAt,
          byStatus: [],
          byPriority: [],
          byCategory: [],
          byDepartment: [],
          createdDaily: [],
        });
      }
      if (path === "/analytics/incidents")
        return send(200, {
          data: [],
          pagination: { ...pagination, pageSize: 10, totalItems: 0, totalPages: 0 },
        });
      if (path === "/map/incidents") {
        state.mapReads++;
        state.mapStatus = url.searchParams.get("status");
        if (state.mapLimited) return send(429, { code: "RATE_LIMITED" }, { "retry-after": "60" });
        if (state.mapLimit) return send(422, { code: "MAP_RESULT_LIMIT" });
        if (url.searchParams.get("scope") === "operational")
          return send(200, { items: [], count: 0, totalIncidents: 0 });
        return send(200, {
          items: [
            {
              type: "INCIDENT",
              incidentId: id(11),
              title: "Punto aproximado",
              status: "PENDING",
              coordinates: coords,
              createdAt,
              coordinatePrecision: "APPROXIMATE",
              canAccessPrivateDetail: false,
            },
          ],
          count: 1,
          totalIncidents: 1,
        });
      }
    }
    state.missed.push(method + " " + url.port + " " + path);
    return send(404, { code: "UNEXPECTED" });
  });
  return {
    ...app,
    state,
    finish: async () => {
      assert.deepEqual(state.missed, []);
      await app.close();
    },
  };
}

async function pick(app, name, type = "image/png") {
  const dialog = app.page.waitForEvent("filechooser");
  await app.click("Elegir fotografía");
  await (await dialog).setFiles({ name, mimeType: type, buffer: png });
}
async function photos(app, tech) {
  const { page, state, click, see, button, fill } = app;
  const collection = tech ? workImages : images;
  await click(tech ? "Incidencia · Fotos del trabajo" : "Reporte · Fotografías");
  if (!tech) {
    await pick(app, "rechazada.txt", "text/plain");
    await see(/Selecciona una fotografía JPEG/);
    await page.waitForFunction(() => window.releasedFiles === 1);
    await pick(app, "prueba.png");
    await fill("Descripción de la foto (opcional)", "Prueba de imagen");
    state.uncertain = true;
    await click("Subir fotografía");
    await see(/El resultado es incierto/);
    assert.ok(await button("Subir fotografía").isDisabled());
    await click("Reporte · Seguimiento");
    await click("Seguir editando");
    assert.equal(await page.evaluate(() => window.releasedFiles), 1);
    await click("Quitar selección");
    await page.waitForFunction(() => window.releasedFiles === 2);
    assert.equal(state.writes.filter((w) => w.path === images).length, 1);
    await pick(app, "abandono.png");
    await see("abandono.png");
    await click("Reporte · Seguimiento");
    await click("Descartar cambios");
    await page.waitForFunction(() => window.releasedFiles === 3);
    await click("Reporte · Fotografías");
    state.uncertain = false;
  }
  await pick(app, tech ? "tecnica.png" : "ciudadana.png");
  await fill("Descripción de la foto (opcional)", "Prueba de imagen");
  await click("Subir fotografía");
  await see("Fotografía añadida.");
  await page.waitForFunction((n) => window.releasedFiles === n, tech ? 1 : 4);
  await button(tech ? /tecnica.png/ : /ciudadana.png/).click();
  await page.locator("img[alt='Prueba de imagen']").waitFor();
  await page.waitForFunction(() => document.querySelector("img[alt='Prueba de imagen']")?.naturalWidth === 1);
  const download = page.waitForEvent("download");
  await click("Descargar imagen");
  const file = await download;
  assert.equal(file.suggestedFilename(), "urbanpulse-" + id(9) + ".png");
  await file.delete();
  await click("Retirar fotografía");
  await app.expectResponse(collection + "/" + id(9), "DELETE", 204, () => click("Retirar"));
  await see("Fotografía retirada.");
  await see("0 de 5 fotografías activas");
}

async function invalidInvitation(open) {
  const app = await fixture(open);
  const { page } = app;
  const path = "/users/me/staff-invitation-redemptions";
  let calls = 0;
  let received = false;
  const sample = "-_xAb123".repeat(5) + "0_A";
  await page.route("http://localhost:8080/api/v1" + path, (route) => {
    const req = route.request();
    if (req.method() !== "POST") return route.fallback();
    calls++;
    received = req.postDataJSON().invitationCode === sample;
    return route.fulfill({ status: 422, headers, json: { code: "INVALID_INVITATION_CODE" } });
  });
  await app.visit("/profile");
  await app.fill("Código de invitación", "  " + sample + "  ");
  await app.click("Canjear invitación");
  await app.see("Este código no es válido para tu cuenta o ha caducado.");
  await app.field("Nombre visible").waitFor();
  assert.ok(received);
  assert.equal(await app.field("Código de invitación").getAttribute("type"), "password");
  assert.equal(await page.evaluate((text) => JSON.stringify(sessionStorage).includes(text), sample), false);
  assert.equal(await page.getByText(/Invitación canjeada/).count(), 0);
  assert.equal(calls, 1);
  await app.finish();
}

async function protectPause(open) {
  const app = await fixture(open);
  const { page } = app;
  await page.setViewportSize({ width: 375, height: 812 });
  await app.visit("/reports/new");
  await app.fill("Título", "Mi aviso en edición");
  await app.fill("Descripción", "Una tapa de registro en mal estado");
  await app.click("Menú");
  const dialog = page.getByRole("dialog", { name: "Menú" });
  await dialog.waitFor();
  app.state.identityUnavailable = true;
  const resume = () => page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  await resume();
  await app.see("Acceso en pausa");
  await dialog.waitFor({ state: "hidden" });
  await app.field("Título").waitFor({ state: "hidden" });
  assert.equal(await page.getByRole("textbox").count(), 0);
  assert.equal(await app.text(user.displayName).isVisible(), false);
  await app.accessibility("Acceso en pausa");
  await app.click("Cerrar sesión");
  await app.click("Seguir editando");
  app.state.identityUnavailable = false;
  await app.click("Volver a consultar");
  await dialog.waitFor();
  await app.click("Cerrar ventana");
  await app.field("Título").waitFor();
  assert.equal(new URL(page.url()).pathname, "/reports/new");
  assert.equal(await app.field("Título").inputValue(), "Mi aviso en edición");
  assert.equal(await app.field("Descripción").inputValue(), "Una tapa de registro en mal estado");
  await app.accessibility("Borrador recuperado");
  app.state.identityUnavailable = true;
  await resume();
  await app.see("Acceso en pausa");
  app.state.expired = true;
  app.state.identityUnavailable = false;
  await app.click("Volver a consultar");
  await app.field("Correo electrónico").waitFor();
  await app.see(/La sesión ya no es válida/);
  assert.equal(await app.field("Título").count(), 0);
  assert.equal(await page.evaluate(() => sessionStorage.getItem("urbanpulse.session.v1")), null);
  assert.equal(app.state.writes.length, 0);
  await app.finish();
}

async function protectScope(open) {
  const app = await fixture(open);
  const { page } = app;
  await app.visit("/reports/new");
  await app.link("Usuarios").waitFor();
  await app.fill("Título", "Borrador de otro ámbito");
  app.state.identityUnavailable = true;
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  await app.see("Acceso en pausa");
  app.state.identityUnavailable = false;
  app.state.citizenOnly = true;
  await app.click("Volver a consultar");
  await app.link("Mis reportes").first().waitFor();
  assert.equal(await app.link("Usuarios").count(), 0);
  assert.equal(
    await page.evaluate(
      () =>
        Array.from(document.querySelectorAll("input")).filter((e) => e.value === "Borrador de otro ámbito")
          .length
    ),
    0
  );
  if (new URL(page.url()).pathname !== "/reports/new") await app.link("Nuevo reporte").first().click();
  assert.equal(await app.field("Título").inputValue(), "");
  assert.equal(app.state.writes.length, 0);
  await app.finish();
}

async function protectTraversal(app) {
  const { page } = app;
  // Las entradas de la ventana superior excluyen las navegaciones internas del mapa.
  const entry = () =>
    page.evaluate(() => [
      location.href,
      history.state.id,
      window.navigation.entries().map((item) => item.key),
    ]);
  const profile = await entry();
  await app.link("Nuevo reporte").first().click();
  await app.fill("Título", "Mi aviso en edición");
  await page.waitForURL("**/reports/new**");
  const editor = await entry();
  assert.equal(editor[2].length, profile[2].length + 1);
  await page.goBack();
  await app.click("Seguir editando");
  assert.deepEqual(await entry(), editor);
  assert.equal(await app.field("Título").inputValue(), "Mi aviso en edición");

  await page.goBack();
  await app.click("Descartar cambios");
  await page.waitForURL("**/profile");
  await app.field("Nombre visible").waitFor();
  const back = await entry();
  assert.deepEqual(back.slice(0, 2), profile.slice(0, 2));
  assert.deepEqual(back[2], editor[2]);
  await app.fill("Nombre visible", "Otra edición");
  await page.goForward();
  await app.click("Seguir editando");
  assert.deepEqual(await entry(), back);
  assert.equal(await app.field("Nombre visible").inputValue(), "Otra edición");

  await page.goForward();
  await app.click("Descartar cambios");
  await page.waitForURL("**/reports/new**");
  assert.equal(await app.field("Título").inputValue(), "");
  assert.deepEqual(await entry(), editor);
  assert.equal(app.state.writes.length, 0);
}

async function dashboardFailures(open) {
  const app = await fixture(open);
  const { state, page } = app;
  await page.clock.install();
  state.dashboardError = 503;
  state.mapLimited = true;
  await app.visit("/dashboard");
  await app.see(/El servicio no está disponible/);
  await app.see("Sin expedientes");
  await app.see(/Espera \d+ s/);
  assert.equal(await app.text("Sin resoluciones").count(), 0);
  assert.ok(await app.button("Actualizar").isDisabled());
  state.dashboardError = 0;
  state.mapLimited = false;
  state.mapLimit = true;
  await page.clock.fastForward(61000);
  assert.equal(state.mapReads, 1);
  await app.click("Actualizar");
  await app.see("Sin resoluciones");
  await app.see(/Hay demasiados puntos/);
  state.mapLimit = false;
  await app.click("Volver a consultar");
  await app.see(/0 en la zona/);
  await page.route("https://tile.openstreetmap.org/**", (r) => r.fulfill({ status: 503, body: "" }));
  await app.click("Cargar calles de OpenStreetMap");
  await app.see(/El callejero no está disponible/);
  await app.see("Sin expedientes");
  state.dashboardError = 403;
  await app.click("Actualizar");
  await app.see("Acceso restringido");
  assert.equal(await app.text("Sin resoluciones").count(), 0);
  assert.equal(await page.locator("iframe").count(), 0);
  await app.finish();
}

async function mapDelay(open) {
  const map = await fixture(open);
  await map.page.clock.install();
  map.state.mapLimited = true;
  await map.visit("/map");
  await map.see(/Espera \d+ s/);
  assert.equal(map.state.mapReads, 1);
  await map.select("Estado", "PENDING");
  await map.see(/Espera \d+ s/);
  assert.equal(map.state.mapReads, 1);
  assert.ok(await map.button("Actualizar").isDisabled());
  assert.ok(await map.button("Volver a consultar").isDisabled());
  await map.page.clock.fastForward(61000);
  await map.text(/Espera \d+ s/).waitFor({ state: "detached" });
  assert.equal(map.state.mapReads, 1);
  map.state.mapLimited = false;
  await map.click("Actualizar");
  await map.see("1 incidencia");
  assert.equal(map.state.mapReads, 2);
  assert.equal(map.state.mapStatus, "PENDING");
  await map.finish();
}
async function uncertainRegistration(open) {
  const signup = await open(375, 812);
  let attempts = 0;
  await signup.page.route("http://localhost:8080/api/v1/auth/register", (route) => {
    if (route.request().method() === "OPTIONS") return route.fulfill({ status: 204, headers });
    attempts++;
    return route.fulfill({ status: 503, headers, json: { code: "UNAVAILABLE" } });
  });
  await signup.visit("/register");
  await signup.fill("Nombre visible", "Usuario de prueba");
  await signup.fill("Correo electrónico", "registro@example.test");
  await signup.fill("Contraseña", "datos-de-prueba");
  await signup.click("Crear cuenta");
  await signup.see(/Comprueba tu correo e intenta iniciar sesión/);
  await signup.field("Contraseña").press("Enter");
  await signup.field("Contraseña").press("Enter");
  assert.ok(await signup.button("Crear cuenta").isDisabled());
  assert.equal(await signup.text(/Comprueba tu correo e intenta iniciar sesión/).count(), 1);
  assert.equal(attempts, 1);
  await signup.close();
}

suite(
  async (open) => {
    await uncertainRegistration(open);
    await mapDelay(open);
    await dashboardFailures(open);
    console.log("OK · panel vacío, espera, 503 parcial, límite del mapa, teselas y revocación");
    console.log("OK · registro incierto y espera del mapa al cambiar filtros");
    const c = await fixture(open);
    c.state.historyUnavailable = true;
    await c.visit(reportPath);
    await c.see(/Ha cambiado el acceso/);
    await c.see("Tapa de registro");
    c.state.historyUnavailable = false;
    await c.click("Volver a consultar");
    await c.see("Aún no hay eventos");
    await c.click("Corregir reporte");
    await c.fill("Título", "Mi corrección local");
    await c.button("Actualizar").first().click();
    await c.click("Seguir editando");
    assert.equal(await c.field("Título").inputValue(), "Mi corrección local");
    assert.equal(c.state.writes.length, 0);
    await c.click("Guardar corrección");
    await c.click("Consultar la versión actual");
    await c.click("Revisar mi borrador");
    assert.equal(await c.field("Título").inputValue(), "Mi corrección local");
    assert.equal(await c.field("Descripción").inputValue(), "Nueva descripción del servidor.");
    assert.equal(c.state.writes[0].etag, '"rev-1"');
    await c.click("Cancelar");
    await c.click("Descartar cambios");
    await c.button("Actualizar").first().click();
    await c.click("Revisar reporte");
    await c.select("Decisión", "REJECT");
    await c.fill("Motivo", "Falta ubicación concreta.");
    await c.click("Reporte · Seguimiento");
    await c.click("Seguir editando");
    await c.click("Rechazar reporte");
    await c.click("Confirmar decisión");
    c.state.readUnavailable = true;
    await c.click("Actualizar detalle");
    await c.see(/El servicio no está disponible/);
    assert.ok(!(await c.field("Motivo").isVisible()));
    c.state.readUnavailable = false;
    await c.click("Volver a consultar");
    await c.button("Usar versión revisada").waitFor();
    assert.equal(await c.field("Motivo").inputValue(), "Falta ubicación concreta.");
    assert.equal(c.state.writes.length, 2);
    assert.equal(c.state.writes[1].version, 2);
    assert.ok(await c.button("Rechazar reporte").isDisabled());
    await c.click("Cancelar");
    await c.click("Descartar cambios");
    console.log("OK · borradores, lectura parcial, 412 y 409 sin reintento");
    await photos(c, false);
    await c.finish();
    const recovery = await fixture(open, true);
    await recovery.visit(casePath);
    await recovery.click("Resolver incidencia");
    await recovery.fill("Notas de resolución", "Texto de resolución recuperado.");
    await recovery.click("Confirmar resolución");
    await recovery.see(/El resultado es incierto/);
    recovery.state.readUnavailable = true;
    await recovery.click("Comprobar estado");
    await recovery.button("Volver a consultar").waitFor();
    assert.ok(!(await recovery.field("Notas de resolución").isVisible()));
    recovery.state.readUnavailable = false;
    await recovery.click("Volver a consultar");
    await recovery.field("Notas de resolución").waitFor();
    assert.equal(await recovery.field("Notas de resolución").inputValue(), "Texto de resolución recuperado.");
    assert.ok(await recovery.button("Confirmar resolución").isDisabled());
    await recovery.click("Comprobar estado");
    await recovery.click("Revisar el borrador");
    assert.ok(await recovery.button("Confirmar resolución").isEnabled());
    assert.equal(recovery.state.writes.length, 1);
    await recovery.finish();
    console.log("OK · recuperación tras una consulta fallida sin repetir la resolución");
    const t = await fixture(open, true);
    await t.visit(casePath);
    await t.click("Resolver incidencia");
    await t.fill("Notas de resolución", "Hay trabajo en curso.");
    await t.click("Incidencia · Comentarios");
    await t.click("Seguir editando");
    assert.equal(await t.field("Notas de resolución").inputValue(), "Hay trabajo en curso.");
    await t.click("Incidencia · Comentarios");
    await t.click("Descartar cambios");
    await t.field("Comentario").waitFor();
    assert.equal(await t.field("Notas de resolución").count(), 0);
    assert.equal(t.state.writes.length, 0);
    await photos(t, true);
    t.state.revoked = true;
    await t.click("Incidencia · Comentarios");
    await t.see(/El recurso no existe/);
    await t.button("Resolver incidencia").waitFor({ state: "detached" });
    await t.finish();
    console.log(
      "OK · ambas colecciones de fotos, lectura privada, descarga, retirada, incertidumbre y pérdida de permiso"
    );
    const territory = await fixture(open);
    await territory.visit("/urban-assets");
    territory.state.contextUnavailable = true;
    await territory.button(/Fuente del parque/).click();
    await territory.see(/El servicio no está disponible/);
    territory.state.contextUnavailable = false;
    await territory.click("Volver a consultar");
    await territory.see("POINT(372400 4064400)");
    await territory.click("Cerrar ventana");
    await territory.click("Modo · Por proximidad");
    await territory.fill("Latitud", "36.71");
    await territory.fill("Longitud", "-4.41");
    await territory.fill("Radio en metros", "5001");
    await territory.click("Buscar cerca");
    await territory.see(/entre 1 y 5000/);
    await territory.fill("Radio en metros", "200");
    await territory.click("Buscar cerca");
    await territory.button(/Fuente del parque/).waitFor();
    territory.state.mapLimit = true;
    await territory.visit("/map");
    await territory.see(/Hay demasiados puntos/);
    territory.state.mapLimit = false;
    await territory.click("Volver a consultar");
    await territory.page.frameLocator("iframe").locator(".up-point.approx").first().click();
    await territory.see("Punto aproximado");
    assert.equal(await territory.link("Abrir incidencia").count(), 0);
    let tiles = 0;
    await territory.page.route("https://tile.openstreetmap.org/**", (route) => {
      tiles++;
      return route.fulfill({ status: 503, contentType: "text/plain", body: "Sin conexión" });
    });
    assert.equal(tiles, 0);
    await territory.page.setViewportSize({ width: 360, height: 800 });
    await territory.click("Cerrar ventana");
    await territory.page.getByRole("dialog").waitFor({ state: "detached" });
    await territory.see(/Al cargar las calles, OpenStreetMap recibe/);
    const consent = territory.text(/Al cargar las calles, OpenStreetMap recibe/);
    const toggle = territory.button("Cargar calles de OpenStreetMap");
    await toggle.scrollIntoViewIfNeeded();
    assert.ok((await consent.boundingBox()).y < (await toggle.boundingBox()).y);
    await toggle.click();
    await territory.see(/El callejero no está disponible/);
    assert.ok(tiles > 0);
    await territory.page.frameLocator("iframe").locator(".up-point.approx").first().waitFor();
    await territory.finish();
    console.log("OK · activo con geometría pública, proximidad, exceso de puntos y privacidad del mapa");
    const limited = await open(375, 812);
    await limited.page.clock.install();
    let attempts = 0;
    await limited.page.route("http://localhost:8080/api/v1/auth/login", (route) => {
      if (route.request().method() === "OPTIONS") return route.fulfill({ status: 204, headers });
      attempts++;
      return route.fulfill({
        status: 429,
        headers: { ...headers, "retry-after": "60" },
        json: { code: "RATE_LIMIT" },
      });
    });
    await limited.visit("/login");
    await limited.fill("Correo electrónico", "limit@example.test");
    await limited.fill("Contraseña", "datos-de-prueba");
    await limited.click("Entrar");
    await limited.see(/Espera (59|60) s/);
    assert.ok(await limited.button("Entrar").isDisabled());
    await limited.page.clock.fastForward(31000);
    await limited.see(/Espera (28|29) s/);
    await limited.field("Contraseña").press("Enter");
    await limited.page.clock.fastForward(31000);
    await limited.text(/Espera \d+ s/).waitFor({ state: "detached" });
    assert.ok(await limited.button("Entrar").isEnabled());
    assert.equal(attempts, 1);
    await limited.close();
    console.log("OK · 429, espera de Retry-After y ausencia de reenvío automático");
    await invalidInvitation(open);
    console.log("OK · canje rechazado sin persistir el código ni alterar los permisos");
    await protectPause(open);
    await protectScope(open);
    console.log("OK · reanudación, borrador oculto durante 503, revocación y cambio de permisos");
    const identity = await fixture(open);
    await identity.page.setViewportSize({ width: 360, height: 800 });
    await identity.visit("/profile");
    await identity.click("Créditos y licencias");
    await identity.click("Manrope");
    await identity.see(/The Manrope Project Authors/);
    await identity.click("Lucide y Feather");
    await identity.see(/Lucide Contributors/);
    await identity.click("Leaflet");
    await identity.see(/Volodymyr Agafonkin/);
    await identity.accessibility("Créditos a 360 px");
    await identity.click("Cerrar ventana");
    console.log("OK · licencias de las fuentes, iconos y mapa disponibles en el dispositivo");
    await identity.page.setViewportSize({ width: 1440, height: 950 });
    await protectTraversal(identity);
    console.log("OK · Atrás, Adelante, conservación del borrador y descarte sin duplicar entradas");
    await identity.page.setViewportSize({ width: 360, height: 800 });
    identity.state.more = true;
    await identity.visit("/reports");
    await identity.click("Siguiente");
    await identity.see(/La continuación ya no es válida/);
    identity.state.more = false;
    await identity.click("Volver al principio");
    await identity.see("Todavía no has enviado reportes");
    identity.state.auditDenied = true;
    await identity.visit(reportPath);
    await identity.see(/Auditoría no ha podido validar la sesión/);
    await identity.see("Tapa de registro");
    identity.state.expired = true;
    await identity.click("Volver a consultar");
    await identity.field("Correo electrónico").waitFor();
    await identity.see(/La sesión ya no es válida/);
    assert.equal(await identity.text("Tapa de registro").count(), 0);
    assert.equal(
      await identity.page.evaluate(() => sessionStorage.getItem("urbanpulse.session.v1") === null),
      true
    );
    await identity.finish();
    const clock = await fixture(open);
    await clock.page.clock.install();
    await clock.visit(reportPath);
    await clock.see("Tapa de registro");
    await clock.page.clock.fastForward(601000);
    await clock.field("Correo electrónico").waitFor();
    await clock.see(/La sesión ya no es válida/);
    assert.equal(await clock.text("Tapa de registro").count(), 0);
    assert.equal(clock.state.writes.length, 0);
    await clock.finish();
    console.log(
      "OK · cursor inválido, caída del callejero, 401 aislado de auditoría, revocación y caducidad local"
    );
  },
  { isolated: true }
);
