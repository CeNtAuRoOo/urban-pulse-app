// Transporte y almacenamiento con respuestas sintéticas. No se usa un servidor.
require("./load-source.cjs");
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { request, retryTime, strongTag, ApiError } = require("../src/services/http.ts");
const { sessionKey, decodeCredential } = require("../src/services/credentials.ts");
const { saveSession, readSession } = require("../src/services/storage.ts");
const { apiUrl } = require("../src/config/api.ts");
const { createdRange } = require("../src/services/dates.ts");
const { auditWhen } = require("../src/services/format.ts");
const { auditQuery, emptyFilters } = require("../src/features/audit/filters.ts");
const { isViewport, normalizeViewport, position } = require("../src/maps/types.ts");
const { coordinates } = require("../src/features/territory/coordinates.ts");

test("Solo se restauran credenciales vigentes y se descartan permisos o datos del usuario almacenados", async (t) => {
  const storage = new Map();
  const previous = Object.getOwnPropertyDescriptor(global, "sessionStorage");
  Object.defineProperty(global, "sessionStorage", {
    configurable: true,
    value: {
      setItem: (key, value) => storage.set(key, value),
      getItem: (key) => storage.get(key),
      removeItem: (key) => storage.delete(key),
    },
  });
  t.after(() => {
    if (previous) Object.defineProperty(global, "sessionStorage", previous);
    else delete global.sessionStorage;
  });
  const credential = { accessToken: "uno.dos.tres", expiresAt: Date.now() + 60000 };
  storage.set(sessionKey, JSON.stringify({ ...credential, roles: ["ADMIN"], actor: { id: "anterior" } }));
  assert.deepEqual(await readSession(), credential);
  assert.deepEqual(JSON.parse(storage.get(sessionKey)), credential);
  await saveSession(null);
  assert.equal(storage.size, 0);
  for (const raw of [
    null,
    "{",
    "null",
    "[]",
    "{}",
    JSON.stringify({ ...credential, expiresAt: Date.now() - 1 }),
    JSON.stringify({ ...credential, accessToken: "mal\nformado" }),
    JSON.stringify({ ...credential, expiresAt: "1500000" }),
  ])
    assert.equal(decodeCredential(raw), null);
});

test("Rechaza orígenes, rutas, escrituras de auditoría o etiquetas de versión no admitidas antes de llamar a fetch", async (t) => {
  assert.equal(
    apiUrl("https://audit.urbanpulse.test/api/v1/", "origen"),
    "https://audit.urbanpulse.test/api/v1"
  );
  for (const value of [
    undefined,
    "/api/v1",
    "file:///tmp",
    "https://usuario@example.test",
    "https://example.test/x",
    "https://example.test?test",
    "https://example.test#local",
  ])
    assert.throws(() => apiUrl(value, "origen"));
  const fetch = t.mock.method(global, "fetch", async () => new Response("{}"));
  for (const path of [
    "https://example.test",
    "//example.test",
    "/auth/login?name=2",
    "/users/%2e%2e",
    "/users/../me",
    "/users\\me",
    "/users#",
  ])
    await assert.rejects(request(path), /Ruta/);
  await assert.rejects(
    request("/audit-events", { method: "POST", service: "audit" }),
    /solo permite consultas/
  );
  for (const etag of ['W/"rev"', "rev", "*", '"a", "b"', '"con espacios"', '"línea\n"']) {
    assert.equal(strongTag(etag), false);
    await assert.rejects(request("/reports/1", { method: "PATCH", etag }), (e) => e.status === 428);
  }
  assert.equal(fetch.mock.callCount(), 0);
});

test("Registro y acceso omiten Authorization, no usan cookies ni siguen redirecciones", async (t) => {
  const fetch = t.mock.method(global, "fetch", async () => new Response("{}"));
  for (const name of ["login", "register"]) {
    await request("/auth/" + name, { method: "POST", body: {} }, "antiguo");
    const { headers, redirect, credentials, cache } = fetch.mock.calls.at(-1).arguments[1];
    assert.equal(headers.has("Authorization"), false);
    assert.equal(credentials, "omit");
    assert.equal(redirect, "error");
    assert.equal(cache, "no-store");
  }
});

test("304 condicional no decodifica JSON ni sustituye el contenido de la versión anterior", async (t) => {
  const etag = '"v1+fG/="';
  const fetch = t.mock.method(
    global,
    "fetch",
    async () => new Response(null, { status: 304, headers: { ETag: etag } })
  );
  const result = await request("/reports/1", { etag });
  assert.equal(fetch.mock.calls[0].arguments[1].headers.get("If-None-Match"), etag);
  assert.equal(result.status, 304);
  assert.equal(result.etag, etag);
  assert.equal(result.data, undefined);
  await assert.rejects(request("/reports/1"), (e) => e.code === "INVALID_RESPONSE");
});

test("Un POST de resultado desconocido solo se envía una vez. Los detalles internos quedan ocultos", async (t) => {
  const fetch = t.mock.method(global, "fetch");
  for (const [i, response] of [
    () => Promise.reject(new Error("detalle interno")),
    () =>
      new Response(JSON.stringify({ detail: "detalle interno", code: "INTERNAL_ERROR" }), { status: 500 }),
    () => new Response("<html>detalle interno</html>", { status: 503 }),
    () => new Response("null", { status: 201 }),
    () => new Response("no JSON", { status: 201 }),
  ].entries()) {
    fetch.mock.mockImplementation(response);
    await assert.rejects(
      request("/reports", { method: "POST", body: {} }),
      (error) => error instanceof ApiError && error.uncertain && !error.message.includes("detalle interno")
    );
    assert.equal(fetch.mock.callCount(), i + 1);
  }
  await assert.rejects(request("/reports"), (e) => e.code === "INVALID_RESPONSE" && !e.uncertain);
});

test("Un 404 no revela el motivo. La validación señala los campos y conserva el UUID de soporte", async (t) => {
  const requestId = "019a0000-0000-7000-8000-000000000101";
  const fetch = t.mock.method(
    global,
    "fetch",
    () =>
      new Response(JSON.stringify({ code: "WORK_ALREADY_DISTRIBUTED", detail: "oculto", requestId }), {
        status: 404,
      })
  );
  await assert.rejects(
    request("/incidents/1"),
    (e) =>
      e.denied &&
      e.requestId === requestId &&
      !e.message.includes("asignado") &&
      !e.message.includes("oculto")
  );
  const errors = ["coordinates.latitude", "description", "desconocido"].map((field) => ({
    field,
    code: "INVALID",
    message: "dato privado",
  }));
  fetch.mock.mockImplementation(
    () => new Response(JSON.stringify({ errors, code: "VALIDATION_ERROR", requestId }), { status: 422 })
  );
  await assert.rejects(
    request("/reports", { method: "POST", body: {} }),
    (e) => e.requestId === requestId && e.message === "Revisa latitud, descripción." && !e.uncertain
  );
});

test("Interrupción explícita cancela también el transporte sin disparar otra petición", async (t) => {
  const controller = new AbortController();
  const fetch = t.mock.method(
    global,
    "fetch",
    async (_, options) =>
      new Promise((resolve, reject) => {
        options.signal.addEventListener("abort", () => reject(options.signal.reason), { once: true });
      })
  );
  const pending = request("/reports/mine", { signal: controller.signal });
  controller.abort();
  await assert.rejects(pending, (e) => e.name === "AbortError");
  assert.equal(fetch.mock.callCount(), 1);
});

test("Retry-After se interpreta en segundos y fecha HTTP, sin cuenta atrás negativa", () => {
  const now = Date.parse("2026-03-01T10:00:00Z");
  assert.equal(retryTime("59", now), now + 59000);
  assert.equal(retryTime(new Date(now + 83000).toUTCString(), now), now + 83000);
  for (const header of [null, "", "0", "invalido", new Date(now - 3000).toUTCString()])
    assert.equal(retryTime(header, now), 0);
});

test("El visor acepta el rango WGS84 y limita cada zoom a la amplitud espacial real", () => {
  const view = { minLat: 36.4, minLon: -5.5, maxLat: 37.5, maxLon: -3.8, zoom: 8.9 };
  assert.ok(isViewport(view));
  assert.equal(normalizeViewport(view).zoom, 8);
  for (const override of [
    { zoom: 23 },
    { maxLat: NaN },
    { minLat: 91 },
    { maxLon: -6 },
    { minLon: -181 },
    { minLat: 37.5 },
  ])
    assert.equal(isViewport({ ...view, ...override }), false);
  assert.ok(position({ latitude: -90, longitude: 180 }));
  assert.equal(position({ latitude: 11, longitude: 181 }), false);
  assert.deepEqual(coordinates({ latitude: "36,7205", longitude: "-4.414", accuracy: "0" }), {
    latitude: 36.7205,
    longitude: -4.414,
    accuracyMeters: 0,
  });
});

test("Las bandejas respetan el día local de 23 o 25 horas y auditoría mantiene la fecha UTC", (t) => {
  const zone = process.env.TZ;
  t.after(() => {
    if (zone === undefined) delete process.env.TZ;
    else process.env.TZ = zone;
  });
  process.env.TZ = "Europe/Madrid";
  assert.deepEqual(createdRange("2026-03-29", "2026-03-29"), {
    createdFrom: "2026-03-28T23:00:00.000Z",
    createdTo: "2026-03-29T21:59:59.999999Z",
  });
  assert.deepEqual(createdRange("2026-10-25", "2026-10-25"), {
    createdFrom: "2026-10-24T22:00:00.000Z",
    createdTo: "2026-10-25T22:59:59.999999Z",
  });
  assert.equal(createdRange("", "2026-02-14").createdFrom, undefined);
  assert.equal(createdRange("2026-02-14", "").createdTo, undefined);
  assert.throws(() => createdRange("2026-02-29", ""));
  assert.throws(() => createdRange("2026-03-01", "2026-02-28"));
  assert.equal(auditWhen("2026-12-26T00:28:00+01:00"), "25/12/2026 · 23:28 UTC");
});

test("Los filtros UTC admiten microsegundos, incluyen el final del día y validan el orden y las fechas", () => {
  const fixed = { ...emptyFilters, fromDate: "2028-02-29", toDate: "2028-02-29" };
  assert.equal(auditQuery(fixed, true).toDate, "2028-02-29T23:59:59.999999Z");
  assert.equal(
    auditQuery({ ...fixed, startTime: "02:30:57.035" }, true).fromDate,
    "2028-02-29T02:30:57.035000Z"
  );
  assert.equal(auditQuery({ ...fixed, startTime: "00:00" }, true).fromDate, "2028-02-29T00:00:00.000000Z");
  for (const edit of [
    { startTime: "24:00" },
    { startTime: "01:00:00.000002", endTime: "01:00:00.000001" },
    { startTime: "00:00:00.1234567" },
    { fromDate: "2027-02-29" },
    { toDate: "2028-03-31" },
    { actorId: "incorrecto" },
  ])
    assert.throws(() => auditQuery({ ...fixed, ...edit }, true));
  assert.throws(() => auditQuery({ ...emptyFilters, startTime: "07:30" }, false));
});
