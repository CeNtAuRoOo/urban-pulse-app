// Las credenciales y toda operación con efectos quedan detrás de las comprobaciones del laboratorio.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { until, withLab } from "./lab.mjs";
import { drain, seedTwice, verifyPair } from "./reconcile.mjs";

const uuid = value => {
  assert.match(value, /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  return value;
};
const correlation = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const fakeId = randomUUID();

function logEvents(lab, service, code) {
  return lab.logs(service).split(/\r?\n/).filter(line => line.startsWith("{"))
    .map(line => JSON.parse(line)).filter(entry => entry.service === service && entry.event === code);
}

async function request(url, token, body, expected = 200, headers = {}) {
  const res = await fetch(url, {
    method: body ? "POST" : "GET",
    signal: AbortSignal.timeout(15000), redirect: "error",
    headers: {
      "X-UrbanPulse-Request-Id": fakeId,
      ...(token ? { authorization: "Bearer " + token } : {}),
      ...(body ? { "content-type": "application/json" } : {}),
      ...headers,
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  assert.equal(res.status, expected, new URL(url).pathname + " devolvió " + res.status);
  if (expected === 204) return;
  const response = await res.json();
  if (expected >= 400) {
    assert.match(res.headers.get("content-type"), /^application\/problem\+json/);
    assert.equal(response.status, expected);
    assert.ok(response.code);
    assert.match(response.requestId, correlation);
    if (headers["X-UrbanPulse-Service-Key"] && expected === 503) assert.equal(response.requestId, fakeId);
    else assert.notEqual(response.requestId, fakeId);
  }
  return response;
}

async function preflight(url, origin, allowed, headers = "authorization") {
  const response = await fetch(url, { method: "OPTIONS", headers: {
    origin, "Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": headers,
  }, signal: AbortSignal.timeout(5000), redirect: "error" });
  assert.equal(response.headers.get("access-control-allow-origin"), allowed ? origin : null);
  if (allowed) {
    assert.equal(response.status, 200);
    const accepted = response.headers.get("access-control-allow-headers").toLowerCase().split(/, */);
    for (const header of headers.split(",")) assert.ok(accepted.includes(header));
    await response.body?.cancel();
  } else {
    assert.equal(response.status, 403);
    if (!url.includes("/internal/")) {
      assert.match(response.headers.get("content-type"), /^application\/problem\+json/);
      const problem = await response.json();
      assert.equal(problem.code, "FORBIDDEN");
      assert.match(problem.requestId, correlation);
    } else await response.body?.cancel();
  }
}

async function delegation(lab, key, report, owner) {
  const id = uuid(report.reportId);
  const history = lab.audit + "/api/v1/reports/" + id + "/history";
  const context = lab.backend + "/internal/v1/audit-access/reports/" + id + "/history-context";
  const category = uuid(lab.sql("insert into categories(name) values('Contexto de auditoría') returning id"));
  // Una copia doble por destino. Solo el conjunto distinto consume el presupuesto.
  lab.sql("update reports set status='VALIDATED',version=version+1 where id='" + id + "'");
  for (const [low, high] of [[1, 1000], [1001, 1001]]) {
    lab.sql(`with destinations as (
      insert into departments(name,code)
        select lpad(i::text,4,'0') || repeat(chr(128678)||chr(34)||chr(92),38) || 'íá', 'XC_' || i
        from generate_series(${low},${high}) i returning id
    ) insert into department_referrals
      (id,incident_id,to_department_id,referred_by_user_id,category_id,reason,referred_at)
      select uuidv7(), r.incident_id, d.id, r.reporter_user_id, '${category}', 'Ensayo', r.associated_at
      from destinations d cross join reports r cross join generate_series(1,2) where r.id='${id}'`);
    if (high === 1000) {
      const response = await fetch(context, { headers: {
        "X-UrbanPulse-Service-Key": key, Authorization: "Bearer " + owner,
      }, signal: AbortSignal.timeout(10000), redirect: "error" });
      assert.equal(response.status, 200);
      const bytes = await response.bytes();
      assert.ok(bytes.length > 65_536 && bytes.length <= 1_572_864);
      assert.equal(Object.keys(JSON.parse(new TextDecoder().decode(bytes)).history.departmentNames).length, 1000);
      assert.ok((await request(history, owner)).data.some(item => item.eventType === "CREATED"));
      console.log("Historial delegado con 1.000 destinos y duplicados. Bytes del contexto", bytes.length);
    } else {
      const problem = await request(history, owner, null, 503);
      assert.equal(problem.code, "BACKEND_UNAVAILABLE");
      for (const service of ["backend", "audit-service"]) {
        await until(() => logEvents(lab, service, "HTTP_ERROR")
          .some(event => event.status === 503 && event.requestId === problem.requestId),
          "la misma petición en ambos registros JSON", 10);
      }
    }
  }
}

function pair(sql, report, actor) {
  const id = uuid(report.reportId);
  const data = sql(`select jsonb_agg(payload::jsonb order by payload::jsonb->>'action') from audit_outbox
    where payload::jsonb->>'requestId' = (select payload::jsonb->>'requestId' from audit_outbox
      where payload::jsonb->>'reportId'='${id}' and payload::jsonb->>'action'='REPORT_CREATED')`);
  const events = JSON.parse(data);
  const created = verifyPair(events, report, actor);
  return { created, events, predicate: " where id in ('" + events.map(e => uuid(e.id)).join("','") + "')" };
}

async function healthy(lab, service) {
  await until(() => lab.inspect(service).State.Health?.Status === "healthy", "salud de " + service, 150);
}

async function verify(lab, env) {
  const { sql, service, exec } = lab;
  const backend = lab.backend + "/api/v1";
  const audit = lab.audit + "/api/v1";
  if (process.argv[2] === "--seed") await seedTwice(lab);
  else lab.identities();

  for (const endpoint of [backend + "/users/me", audit + "/audit-events"]) {
    await preflight(endpoint, "http://localhost:8888", true, endpoint.startsWith(backend)
      ? "authorization,if-match" : "authorization");
    await preflight(endpoint, "https://example.org", true);
    await preflight(endpoint, "https://other.invalid", false);
    const errors = await Promise.all([1, 2].map(() => request(endpoint, null, null, 401)));
    assert.notEqual(errors[0].requestId, errors[1].requestId);
  }
  await preflight(lab.backend + "/internal/v1/audit-access/me", "http://localhost:8888", false);
  const login = role => request(backend + "/auth/login", null,
    { email: "demo." + role + "@urbanpulse.test", password: "demo-password" });
  const [citizen, admin, auditor, operator] = await Promise.all(["citizen", "admin", "auditor", "operator"].map(login));
  for (const session of [citizen, admin, auditor, operator]) {
    assert.ok(session.accessToken);
    assert.deepEqual(Object.keys(session.user).sort(), ["displayName", "emailVerified", "id", "roles"]);
    uuid(session.user.id);
  }
  const create = title => request(backend + "/reports", citizen.accessToken, {
    title, description: "Descripción privada del ensayo", coordinates: { latitude: 36.72, longitude: -4.42 },
  }, 201);
  let report, origin;
  try {
    exec("rabbitmq", "rabbitmqctl", "stop_app");
    service("restart", "backend");
    await healthy(lab, "backend");
    report = await create("Pavimento deteriorado");
    origin = pair(sql, report, citizen.user.id);
    await until(() => sql("select count(*) from audit_outbox" + origin.predicate +
      " and state='PENDING' and attempts>0") === "2", "dos hechos pendientes");
    assert.equal(sql("select count(*) from audit_events" + origin.predicate, true), "0");
    console.log("Dominio disponible sin broker. Alta atómica y dos hechos recuperables.");
  } finally {
    exec("rabbitmq", "rabbitmqctl", "start_app");
  }
  await drain(lab);
  const event = origin.created;
  const query = "?reportId=" + uuid(report.reportId);
  const range = "&fromDate=" + encodeURIComponent(event.occurredAt) + "&toDate=" + encodeURIComponent(event.occurredAt);
  for (const { accessToken } of [admin, auditor]) {
    for (const source of origin.events) {
      const detail = await request(audit + "/audit-events/" + source.id, accessToken);
      for (const [key, value] of Object.entries(source)) if (value != null) assert.deepEqual(detail[key], value);
    }
    const result = await request(audit + "/audit-events" + query, accessToken);
    assert.deepEqual(result.data.map(e => e.id), [event.id]);
    assert.equal(result.pagination.nextCursor, null);
    assert.equal((await request(audit + "/audit-statistics" + query + range, accessToken)).totalEvents, 1);
    await request(audit + "/audit-statistics" + query, accessToken, null, 400);
  }
  for (const user of [operator, citizen]) await request(audit + "/audit-events", user.accessToken, null, 403);
  const history = audit + "/reports/" + report.reportId + "/history";
  await request(history, auditor.accessToken, null, 404);
  const item = (await request(history, citizen.accessToken)).data[0];
  assert.equal(item.id, event.id);
  assert.equal(item.eventType, "CREATED");

  // El consumidor debe ver las dos reentregas sin insertar otras filas.
  sql("update audit_outbox set state='PENDING',published_at=null,next_attempt_at=now()" + origin.predicate);
  await until(() => {
    const received = logEvents(lab, "audit-service", "AUDIT_CONSUMED");
    return origin.events.every(e => received.some(entry => entry.eventId === e.id && entry.inserted === false));
  }, "deduplicación de los dos mensajes");
  await drain(lab);
  await delegation(lab, env.AUDIT_SERVICE_KEY, report, citizen.accessToken);

  // La consulta depende de la identidad delegada. La ingesta sigue disponible durante su caída.
  service("stop", "audit-service");
  assert.ok([0, 143].includes(lab.inspect("audit-service").State.ExitCode));
  assert.equal(lab.inspect("audit-service").State.Running, false);
  await assert.rejects(fetch(lab.audit + "/actuator/health/liveness", {
    signal: AbortSignal.timeout(3000), redirect: "error",
  }));
  const pending = await create("Baldosa suelta");
  const second = pair(sql, pending, citizen.user.id);
  await until(() => sql("select count(*) from audit_outbox" + second.predicate +
    " and state='PUBLISHED'") === "2", "dos mensajes confirmados sin consumidor");
  assert.equal(sql("select count(*) from audit_events" + second.predicate, true), "0");
  service("stop", "backend");
  assert.ok([0, 143].includes(lab.inspect("backend").State.ExitCode));
  assert.equal(lab.inspect("backend").State.Running, false);
  await assert.rejects(fetch(backend + "/users/me", { signal: AbortSignal.timeout(3000), redirect: "error" }));
  service("start", "audit-service");
  await healthy(lab, "audit-service");
  await drain(lab);
  const eventUrl = audit + "/audit-events/" + second.created.id;
  assert.equal((await request(eventUrl, admin.accessToken, null, 503)).code, "BACKEND_UNAVAILABLE");
  assert.equal((await request(lab.audit + "/actuator/health/liveness")).status, "UP");
  assert.equal((await request(lab.audit + "/actuator/health/ingestion")).status, "UP");
  service("start", "backend");
  await healthy(lab, "backend");
  await lab.ready(false);
  assert.equal((await request(eventUrl, admin.accessToken)).id, second.created.id);

  const health = lab.backend + "/internal/v1/audit-access/health";
  const readiness = lab.backend + "/actuator/health/readiness";
  const liveness = lab.backend + "/actuator/health/liveness";
  assert.deepEqual(await request(readiness), { status: "UP" });
  const technical = { "X-UrbanPulse-Service-Key": env.AUDIT_SERVICE_KEY };
  await request(health, null, null, 204, technical);
  service("stop", "postgres");
  await request(health, null, null, 503, technical);
  await until(() => lab.inspect("backend").State.Health.Status === "unhealthy",
    "la sonda de negocio con PostgreSQL detenido", 100);
  assert.deepEqual(await request(liveness), { status: "UP" });
  const unavailable = await fetch(readiness);
  assert.equal(unavailable.status, 503);
  assert.equal((await unavailable.json()).status, "DOWN");
  const checks = lab.inspect("backend").State.Health.Log;
  assert.ok(checks.some(check => check.ExitCode !== 0 && check.Output.includes("503")),
    "El healthcheck debe distinguir una dependencia inaccesible de un servidor sin respuesta.");
  assert.ok(checks.every(check => !check.Output.includes(env.AUDIT_SERVICE_KEY)), "La sonda expone la clave.");
  service("start", "postgres");
  await healthy(lab, "postgres");
  await healthy(lab, "backend");
  assert.deepEqual(await request(readiness), { status: "UP" });
  await lab.ready(false);
  await request(health, null, null, 204, technical);
  assert.equal((await request(eventUrl, admin.accessToken)).id, second.created.id);
  await drain(lab);
  console.log("Verificados los dos hechos de cada alta, reentregas, permisos, correlación y recuperación.");
}

assert.ok(process.argv.length === 2 || (process.argv.length === 3 && process.argv[2] === "--seed"),
  "Uso: node tools/integration/integration-e2e.mjs [--seed]");
await withLab(verify);
