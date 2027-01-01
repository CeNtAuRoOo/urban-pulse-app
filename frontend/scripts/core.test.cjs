require("./load-source.cjs");
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { updateReport, reportFields } = require("../src/features/reports/report-form.ts");
const { request, ApiError } = require("../src/services/http.ts");
const { textLength, password } = require("../src/services/validation.ts");
const original = {
  title: "Farola averiada",
  description: "La farola no funciona desde ayer.",
  category: { id: "019a0000-0000-7000-8000-000000000101" },
  location: { coordinates: { latitude: 36.7, longitude: -4.4, accuracyMeters: 2 } },
};
test("PATCH omite categoría conservada, respeta la categoría bloqueada y solo transmite cambios", () => {
  const values = reportFields(original);
  assert.deepEqual(updateReport({ ...values, title: "Farola reparada parcialmente" }, original, true), {
    title: "Farola reparada parcialmente",
  });
  assert.deepEqual(updateReport({ ...values, categoryId: "" }, original, true), { categoryId: null });
  const categoryId = "019a0000-0000-7000-8000-000000000102";
  assert.deepEqual(updateReport({ ...values, categoryId }, original, true), { categoryId });
  assert.deepEqual(updateReport({ ...values, categoryId, title: "Otra farola" }, original, false), {
    title: "Otra farola",
  });
  assert.throws(() => updateReport(values, original, true), /No hay cambios/);
});
test("Coordenadas completas, números y precisión opcional", () => {
  const values = reportFields(original);
  const moved = (fields) =>
    updateReport({ ...values, position: { ...values.position, ...fields } }, original, true);
  assert.deepEqual(moved({ latitude: "37", accuracy: "" }), {
    coordinates: { latitude: 37, longitude: -4.4 },
  });
  assert.deepEqual(moved({ longitude: "-4,38" }), {
    coordinates: { latitude: 36.7, longitude: -4.38, accuracyMeters: 2 },
  });
  for (const fields of [
    { latitude: "" },
    { latitude: "91" },
    { longitude: "Infinity" },
    { accuracy: "-1" },
    { accuracy: "0x11" },
    { longitude: "1.2.3" },
  ])
    assert.throws(() => moved(fields));
});
test("Límites Unicode y contraseña BCrypt en bytes", () => {
  assert.equal(textLength("😀".repeat(150), 5, 150, "Título").length, 300);
  assert.throws(() => textLength("😀".repeat(151), 5, 150, "Título"));
  assert.throws(() => textLength("ab\ud800cd", 5, 150, "Título"));
  assert.throws(() => password("á".repeat(37)));
});
test("Cliente conserva ETag literal, query segura y cabeceras de respuesta", async (t) => {
  t.mock.method(global, "fetch", async (url, options) => {
    assert.equal(url.searchParams.get("email"), "name+tag@example.test");
    assert.equal(options.headers.get("If-Match"), '"sha256-opaque"');
    assert.equal(options.headers.get("Authorization"), "Bearer test-only-token");
    return new Response('{"id":"1"}', {
      status: 200,
      headers: { ETag: '"sha256-next"', Location: "/api/v1/reports/1" },
    });
  });
  const result = await request(
    "/reports/1",
    {
      method: "PATCH",
      body: { title: "Corregido" },
      etag: '"sha256-opaque"',
      query: { email: "name+tag@example.test" },
    },
    "test-only-token"
  );
  assert.equal(result.etag, '"sha256-next"');
  assert.equal(result.location, "/api/v1/reports/1");
});
test("204 y 202 vacíos, POST sin cuerpo, 412 sin reintento y Retry-After", async (t) => {
  let calls = 0;
  t.mock.method(global, "fetch", async (_url, options) => {
    calls++;
    assert.equal(options.body, undefined);
    assert.equal(options.headers.has("Content-Type"), false);
    if (calls <= 2) return new Response(null, { status: calls === 1 ? 204 : 202 });
    return new Response(JSON.stringify({ code: calls === 3 ? "PRECONDITION_FAILED" : "RATE_LIMITED" }), {
      status: calls === 3 ? 412 : 429,
      headers: { "Retry-After": "60" },
    });
  });
  assert.equal((await request("/example", { method: "POST" })).data, undefined);
  assert.equal((await request("/example", { method: "POST" })).status, 202);
  await assert.rejects(request("/example"), (error) => error instanceof ApiError && error.status === 412);
  assert.equal(calls, 3);
  await assert.rejects(request("/example"), (error) => error.status === 429 && error.retryAfter === "60");
});

const {
  returnTarget,
  incidentHref,
  saveView,
  savedView,
  clearNavigation,
} = require("../src/services/navigation.ts");
const { permissions } = require("../src/services/permissions.ts");
const { normalizeViewport } = require("../src/maps/types.ts");
test("Retorno contextual sin exponer filtros o cursores en la URL", () => {
  const source = "/departmental";
  saveView(source, { page: 3, priority: "HIGH" });
  const url = new URL(incidentHref("incident-1", source), "https://urbanpulse.test");
  assert.equal(returnTarget(url.searchParams.get("from")).href, source);
  assert.deepEqual(savedView(source, {}), { page: 3, priority: "HIGH" });
  assert.equal(url.searchParams.has("priority"), false);
  assert.equal(returnTarget("/map").label, "Mapa de incidencias");
  assert.equal(returnTarget("/reports/019a0000-0000-7000-8000-000000000101").label, "Reporte");
  for (const path of [
    "https://example.org",
    "//example.org",
    "/map/../reports",
    "/map\\evil",
    "/map?x=1",
    "/reports/invalid",
    "toString",
  ])
    assert.equal(returnTarget(path).href, "/reports");
  clearNavigation();
  assert.equal(savedView(source, 1), 1);
});
test("Permisos globales, titularidad y estados se mantienen separados", () => {
  const citizen = {
    id: "a",
    active: true,
    emailVerified: true,
    roles: ["CITIZEN"],
    memberships: [{ role: "TECHNICIAN", department: { id: "unit", active: true }, leftAt: null }],
  };
  const reported = { reporter: { id: "a" }, status: "REPORTED" };
  assert.equal(permissions(citizen, reported).staff, false);
  assert.equal(permissions(citizen, reported).edit, true);
  assert.equal(permissions({ ...citizen, roles: ["CITIZEN", "ADMIN"] }, reported).review, false);
  assert.equal(
    permissions({ ...citizen, roles: ["CITIZEN", "OPERATOR"] }, { ...reported, reporter: { id: "b" } })
      .review,
    true
  );
  assert.equal(permissions(citizen, { ...reported, status: "AWAITING_INFORMATION" }).respond, true);
  assert.equal(permissions(citizen, { ...reported, status: "VALIDATED" }).attachments, false);
  assert.equal(permissions({ ...citizen, active: false }, reported).edit, false);
});
test("Viewport ajusta el zoom al límite de amplitud real del backend", () => {
  const v = normalizeViewport({ minLat: 36, minLon: -5, maxLat: 37, maxLon: -4, zoom: 18 });
  assert.ok(v.maxLon - v.minLon <= 1440 / 2 ** v.zoom);
  assert.ok(v.zoom <= 18);
});
test("Evidencias utilizan multipart sin Content-Type manual y descarga autenticada", async (t) => {
  const form = new FormData();
  form.append("file", new Blob(["test"], { type: "image/png" }), "qa.png");
  t.mock.method(global, "fetch", async (_url, options) => {
    assert.equal(options.headers.get("Authorization"), "Bearer test-token");
    if (options.method === "POST") {
      assert.equal(options.body, form);
      assert.equal(options.headers.has("Content-Type"), false);
      return new Response("{}", { status: 201 });
    }
    assert.match(options.headers.get("Accept"), /image\/png/);
    return new Response(new Blob(["image"], { type: "image/png" }), { status: 200 });
  });
  await request("/reports/1/attachments", { method: "POST", body: form }, "test-token");
  const result = await request("/reports/1/attachments/1/content", { responseType: "blob" }, "test-token");
  assert.equal(await result.data.text(), "image");
});

const { UnsavedChanges } = require("../src/services/unsaved-changes.ts");
const { createReportHref, returnTarget: formReturn } = require("../src/services/navigation.ts");
test("Cancelación de un formulario conserva los otros borradores de la pantalla", () => {
  const changes = new UnsavedChanges();
  assert.equal(changes.has(), false);
  changes.update("profile", true);
  changes.update("password", true);
  changes.clear("profile");
  assert.equal(changes.has("profile"), false);
  assert.equal(changes.has("password"), true);
  changes.update("password", false);
  assert.equal(changes.has(), false);
  changes.update("incident", true);
  changes.clear();
  assert.equal(changes.has(), false);
});
test("Crear reporte recupera solo orígenes permitidos", () => {
  const source = "/review";
  const link = new URL(createReportHref(source), "https://urbanpulse.test");
  assert.equal(link.pathname, "/reports/new");
  assert.equal(formReturn(link.searchParams.get("from")).href, source);
  assert.equal(formReturn(undefined).href, "/reports");
  assert.equal(
    new URL(createReportHref("https://external.test"), "https://urbanpulse.test").searchParams.get("from"),
    "/reports"
  );
});

test("Atrás y Adelante conservan el historial y permiten continuar editando", (t) => {
  const { installBrowserNavigationGuard } = require("../src/platform/navigation-guard.web.ts");
  const listeners = new Map();
  let index = 0,
    pending,
    delivered = 0;
  const entries = [{ id: "initial" }];
  const history = {
    get state() {
      return entries[index];
    },
    pushState(state) {
      entries.splice(++index, entries.length, state);
    },
    replaceState(state) {
      entries[index] = state;
    },
    go(delta) {
      index += delta;
      assert.ok(index >= 0 && index < entries.length);
      let stopped = false;
      listeners.get("popstate")?.({
        state: entries[index],
        stopImmediatePropagation() {
          stopped = true;
        },
      });
      if (!stopped) delivered++;
    },
  };
  global.window = undefined;
  t.after(() => {
    delete global.window;
  });
  t.mock.property(global, "window", {
    history,
    addEventListener(name, fn) {
      listeners.set(name, fn);
    },
    removeEventListener(name) {
      listeners.delete(name);
    },
  });
  const changes = new UnsavedChanges();
  const cleanup = installBrowserNavigationGuard(() => ({
    changes,
    request(action) {
      pending = action;
    },
  }));
  history.pushState({ id: "form" }, "", "/reports/new");
  changes.update("form", true);
  history.go(-1);
  assert.equal(index, 1);
  assert.equal(delivered, 0);
  assert.equal(history.state.id, "form");
  assert.equal(entries.length, 2);
  // Staying means no action is dispatched; a second Back can still be confirmed.
  pending = undefined;
  history.go(-1);
  changes.clear();
  pending();
  assert.equal(index, 0);
  assert.equal(delivered, 1);
  history.go(1);
  assert.equal(index, 1);
  assert.equal(delivered, 2);
  cleanup();
  assert.equal(listeners.size, 0);
});

const { TemporaryFile, isPickerCacheCopy } = require("../src/services/temporary-file.ts");
test("Fotografía: un fallo conserva la copia para reintentar; éxito/cancelación la liberan una vez", async () => {
  let deleted = 0;
  const file = new TemporaryFile(async () => {
    deleted++;
  });
  await assert.rejects(
    file.use(async () => {
      throw new Error("red");
    }),
    /red/
  );
  assert.equal(deleted, 0);
  await file.use(async () => "subida correcta");
  await file.dispose();
  await file.dispose();
  assert.equal(deleted, 1);
  await assert.rejects(
    file.use(async () => {}),
    /no está seleccionada/
  );
});
test("Abandono durante subida: no borrar mientras el transporte lee la fotografía", async () => {
  let finish,
    deleted = 0;
  const file = new TemporaryFile(async () => {
    deleted++;
  });
  const upload = file.use(
    () =>
      new Promise((resolve) => {
        finish = resolve;
      })
  );
  await file.dispose();
  assert.equal(deleted, 0);
  finish();
  await upload;
  assert.equal(deleted, 1);
});
test("Solo se reconocen copias UUID de DocumentPicker dentro de la caché privada", () => {
  const root = "file:///private/app/cache/",
    uuid = "11111111-2222-4333-8444-555555555555.png";
  assert.equal(isPickerCacheCopy(root + "DocumentPicker/" + uuid, root), true);
  for (const uri of [
    "content://photos/" + uuid,
    "file:///photos/" + uuid,
    root + "DocumentPicker/original.png",
    root + "DocumentPicker/../" + uuid,
    root + "DocumentPicker/" + uuid + "/child",
    root + "DocumentPicker/" + uuid + "%2fchild",
    root + "DocumentPicker/" + uuid + "?original=yes",
  ])
    assert.equal(isPickerCacheCopy(uri, root), false, uri);
  assert.equal(isPickerCacheCopy(root + "DocumentPicker/" + uuid, null), false);
});
test("Guardar un formulario detecta borradores vecinos sin desregistrarlos antes del resultado", () => {
  const forms = new UnsavedChanges();
  forms.update("correction", true);
  forms.update("review", true);
  assert.equal(forms.hasOther("correction"), true);
  assert.equal(forms.hasOther("review"), true);
  forms.clear("correction");
  assert.equal(forms.has("review"), true);
  assert.equal(forms.hasOther("review"), false);
});

test("Limpieza nativa: únicamente borra el archivo temporal adoptado; no directorios ni originales", async () => {
  const source = require("node:fs").readFileSync(require.resolve("../src/platform/files.native.ts"), "utf8");
  const compiled = require("typescript").transpileModule(source, {
    compilerOptions: { module: require("typescript").ModuleKind.CommonJS },
  }).outputText;
  const deleted = [],
    inspected = [];
  const cache = "file:///private/app/cache/";
  const uri = cache + "DocumentPicker/11111111-2222-4333-8444-555555555555.png";
  let directory = false;
  const fakeFs = {
    Paths: { cache: { uri: cache } },
    File: class {
      constructor(path) {
        inspected.push(path);
        this.uri = path;
      }
      get exists() {
        return !directory;
      }
      delete() {
        deleted.push(this.uri);
      }
    },
  };
  const module = { exports: {} };
  new Function("require", "module", "exports", compiled)(
    (name) =>
      name === "expo-file-system"
        ? fakeFs
        : name === "expo-sharing"
          ? {}
          : require("../src/services/temporary-file.ts"),
    module,
    module.exports
  );
  await module.exports.pickerTemporaryFile("file:///photos/original.png").dispose();
  await module.exports.pickerTemporaryFile("content://photos/original").dispose();
  assert.deepEqual(inspected, []);
  const owned = module.exports.pickerTemporaryFile(uri);
  await owned.dispose();
  await owned.dispose();
  assert.deepEqual(deleted, [uri]);
  directory = true;
  await module.exports.pickerTemporaryFile(uri).dispose();
  assert.deepEqual(deleted, [uri]);
});

test("AUDITOR solo añade lectura general y se combina con OPERATOR", () => {
  const { permissions } = require("../src/services/permissions.ts");
  const auditor = { id: "a", emailVerified: true, active: true, roles: ["CITIZEN", "AUDITOR"] };
  const access = permissions(auditor, { reporter: { id: "b" }, status: "REPORTED" });
  assert.equal(access.audit, true);
  assert.equal(access.staff || access.admin || access.edit || access.review, false);
  assert.equal(permissions({ ...auditor, emailVerified: false }).audit, false);
  assert.equal(permissions({ ...auditor, roles: ["CITIZEN", "OPERATOR"] }).audit, false);
  assert.equal(permissions({ ...auditor, roles: [...auditor.roles, "OPERATOR"] }).staff, true);
});
test("Auditoría limita las estadísticas a 31 fechas UTC inclusivas", () => {
  const { recentRange, dateRange } = require("../src/services/dates.ts");
  const dates = recentRange(new Date("2026-03-01T00:15:00Z"));
  assert.deepEqual(dates, { fromDate: "2026-01-30", toDate: "2026-03-01" });
  assert.doesNotThrow(() => dateRange(dates.fromDate, dates.toDate, true));
  assert.throws(() => dateRange("2026-01-29", dates.toDate, true));
  assert.throws(() => dateRange(dates.toDate, dates.fromDate, true));
  assert.throws(() => dateRange(undefined, dates.toDate, true));
});
test("El cliente de auditoría usa su origen y solo envía el Bearer de usuario", async (t) => {
  const { AUDIT_API_URL } = require("../src/config/api.ts");
  t.mock.method(global, "fetch", async (url, options) => {
    assert.equal(url.href, AUDIT_API_URL + "/audit-events?pageSize=10&cursor=next");
    assert.deepEqual([...options.headers.keys()], ["accept", "authorization"]);
    assert.equal(options.headers.get("Authorization"), "Bearer synthetic");
    return new Response("{}", { status: 503 });
  });
  await assert.rejects(
    request("/audit-events", { service: "audit", query: { pageSize: 10, cursor: "next" } }, "synthetic"),
    { status: 503 }
  );
  await assert.rejects(
    request("/audit-events", { service: "audit", method: "POST" }),
    /solo permite consultas/
  );
});

test("El cliente de contexto usa su origen y solo envía el Bearer de usuario", async (t) => {
  const { CONTEXT_API_URL } = require("../src/config/api.ts");
  t.mock.method(global, "fetch", async (url, options) => {
    assert.equal(url.href, CONTEXT_API_URL + "/urban-assets?pageSize=10&cursor=next");
    assert.deepEqual([...options.headers.keys()], ["accept", "authorization"]);
    assert.equal(options.headers.get("Authorization"), "Bearer synthetic");
    return new Response("{}", { status: 503 });
  });
  await assert.rejects(
    request("/urban-assets", { service: "context", query: { pageSize: 10, cursor: "next" } }, "synthetic"),
    { status: 503 }
  );
  await assert.rejects(
    request("/urban-assets", { service: "context", method: "POST" }),
    /solo permite consultas/
  );
});

test("El DTO de activos coincide con el contrato publicado de contexto", () => {
  const ts = require("typescript");
  const spec = require("../../docs/api/urban-context-service/openapi.json");
  const schema = spec.components.schemas.Asset;
  const source = require("node:fs").readFileSync(require.resolve("../src/types/operations.ts"), "utf8");
  const file = ts.createSourceFile("operations.ts", source, ts.ScriptTarget.Latest);
  const asset = file.statements.find((node) => ts.isInterfaceDeclaration(node) && node.name.text === "Asset");
  const fields = Object.fromEntries(
    asset.members.map((field) => {
      assert.equal(field.questionToken, undefined);
      return [field.name.text, field.type.getText(file)];
    })
  );
  assert.deepEqual(Object.keys(fields).sort(), [...schema.required].sort());
  for (const [name, property] of Object.entries(schema.properties)) {
    const types = (property.anyOf ?? [property]).map(({ type }) => (type === "integer" ? "number" : type));
    assert.deepEqual(fields[name].split(" | ").sort(), types.sort(), name);
  }
});

test("El panel admite 90 días civiles contiguos y exige las dos fechas del periodo", () => {
  const { dateRange } = require("../src/services/dates.ts");
  assert.doesNotThrow(() => dateRange("2026-01-01", "2026-03-31", 90));
  assert.doesNotThrow(() => dateRange("2026-10-25", "2026-10-25", 90));
  assert.throws(() => dateRange("2026-01-01", "2026-04-01", 90), /90 días/);
  assert.throws(() => dateRange("2026-03-29", "", 90), /dos fechas/);
});

test("El inicio operativo requiere un rol global o una pertenencia vigente", () => {
  const { permissions } = require("../src/services/permissions.ts");
  const base = { active: true, emailVerified: true, roles: ["CITIZEN", "AUDITOR"] };
  const membership = { department: { active: true }, role: "TECHNICIAN" };
  const access = (m) => permissions({ ...base, memberships: [m] }).dashboard;
  assert.equal(permissions(base).dashboard, false);
  assert.equal(permissions({ ...base, roles: [...base.roles, "OPERATOR"] }).dashboard, true);
  assert.equal(access(membership), true);
  assert.equal(access({ ...membership, role: "DEPARTMENT_COORDINATOR" }), true);
  assert.equal(access({ ...membership, leftAt: "2026-03-29T00:00:00Z" }), false);
  assert.equal(access({ ...membership, department: { active: false } }), false);
});
