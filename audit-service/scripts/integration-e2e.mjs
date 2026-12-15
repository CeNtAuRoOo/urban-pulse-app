// Solo contra un proyecto Compose de ensayo aislado. No acepta destinos HTTP externos.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { setTimeout as wait } from "node:timers/promises";
const project = process.argv[2];
assert.match(project ?? "", /^up-audit-check-[a-z0-9-]+$/);
const development = process.argv[3] === "--development";
assert.ok(process.argv.length === 3 || (development && process.argv.length === 4));
const stack = development
  ? ["-f", "compose.yaml"]
  : ["--env-file", "audit-service/.env.integration.example", "-f", "compose.audit-integration.yaml"];
function compose(args, input) {
  return execFileSync("docker", ["compose", "-p", project, ...stack, ...args], {
    encoding: "utf8",
    input,
    timeout: 45000,
  }).trim();
}
const exec = (service, ...args) => compose(["exec", "-T", service, ...args]);
const sql = (query, audit = false) =>
  exec(
    audit ? "audit-postgres" : "postgres",
    "psql",
    "-XAtq",
    "-v",
    "ON_ERROR_STOP=1",
    "-U",
    audit ? "audit_owner" : "urbanpulse",
    "-d",
    audit ? "audit" : "urban-pulse",
    "-c",
    query
  );
const backend = "http://127.0.0.1:8080/api/v1",
  audit = "http://127.0.0.1:8081/api/v1";
async function request(url, token, body, expected = 200) {
  const res = await fetch(url, {
    method: body ? "POST" : "GET",
    signal: AbortSignal.timeout(10000),
    headers: {
      ...(token ? { authorization: "Bearer " + token } : {}),
      ...(body ? { "content-type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  assert.equal(res.status, expected, url + " devolvió " + res.status);
  return res.json();
}
async function until(test, attempts = 60) {
  for (let i = 0; i < attempts; i++) {
    if (await test()) return;
    await wait(1000);
  }
  throw Error("Se agotó el plazo de entrega");
}
for (const [service, port] of [
  ["backend", 8080],
  ["audit-service", 8081],
])
  assert.equal(compose(["port", service, String(port)]), "127.0.0.1:" + port);
assert.equal(sql("select current_setting('urbanpulse.environment')"), "compose-dev");
await until(async () => {
  try {
    return (await fetch(backend + "/users/me", { signal: AbortSignal.timeout(2000) })).status === 401;
  } catch {
    return false;
  }
});
assert.equal(sql("select to_regclass('public.audit_events') is null"), "t");
assert.equal(sql("select count(*) from flyway_schema_history where version='4' and success"), "1");
console.log("V4 verificada: sin registro general en la base de dominio.");
if (development) {
  // No sustituir el seed habitual por identidades mínimas ni operar con un almacén externo.
  exec(
    "backend",
    "sh",
    "-ec",
    `
    test "$AWS_ENDPOINT_URL_S3" = http://127.0.0.1:9
    test -n "$AWS_REGION"
    test -n "$AWS_ACCESS_KEY_ID"
    test -n "$AWS_SECRET_ACCESS_KEY"
    test -n "$STORAGE_BUCKET"
    test "$AUDIT_PUBLISHER_ENABLED" = true
  `
  );
  assert.equal(compose(["port", "frontend", "8888"]), "127.0.0.1:8888");
  assert.equal(sql("select count(*) from dev_seed_completed"), "1");
  assert.ok(Number(sql("select count(*) from reports")) >= 10000);
  // El publicador procesa el seed antes que el alta de prueba.
  await until(() => sql("select count(*) from audit_outbox where state <> 'PUBLISHED'") === "0", 600);
  await until(
    () => sql("select count(*) from audit_events", true) === sql("select count(*) from audit_outbox")
  );
  console.log("Desarrollo: seed completo entregado, publicador activo y almacenamiento de prueba aislado.");
} else if (sql("select count(*) from users") === "0")
  compose(
    [
      "exec",
      "-T",
      "postgres",
      "psql",
      "-X",
      "-v",
      "identities_only=1",
      "-U",
      "urbanpulse",
      "-d",
      "urban-pulse",
    ],
    readFileSync("backend/dev/database/seed.sql")
  );
const login = (role) =>
  request(backend + "/auth/login", null, {
    email: "demo." + role + "@urbanpulse.test",
    password: "demo-password",
  });
const [citizen, admin, auditor, operator] = await Promise.all(
  ["citizen", "admin", "auditor", "operator"].map(login)
);
const uuid = (value) => {
  assert.match(value, /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  return value;
};
let report, event;
try {
  exec("rabbitmq", "rabbitmqctl", "stop_app");
  report = await request(
    backend + "/reports",
    citizen.accessToken,
    {
      title: "Pavimento deteriorado",
      description: "Descripción privada del ensayo",
      coordinates: { latitude: 36.72, longitude: -4.42 },
    },
    201
  );
  const filter = "payload::jsonb->>'reportId'='" + uuid(report.reportId) + "'";
  event = JSON.parse(sql("select payload from audit_outbox where " + filter));
  uuid(event.id);
  assert.equal(event.actorUserId, citizen.user.id);
  assert.equal(event.resourceId, report.reportId);
  assert.equal(event.incidentId, uuid(report.incidentId));
  assert.equal(event.action, "REPORT_CREATED");
  assert.equal(event.occurredAt, report.createdAt);
  assert.deepEqual(event.details, { version: "0" });
  assert.doesNotMatch(JSON.stringify(event), /privada|password|@urbanpulse/);
  assert.match(event.requestId, /^[0-9a-f-]{36}$/);
  assert.equal(
    sql("select count(*) from audit_outbox where payload::jsonb->>'requestId'='" + event.requestId + "'"),
    "2"
  );
  await until(
    () => sql("select count(*) from audit_outbox where state='PENDING' and attempts>0 and " + filter) === "1"
  );
  assert.equal(sql("select count(*) from audit_events where id='" + event.id + "'", true), "0");
  console.log(
    "Operación confirmada sin broker; reserva recuperable y correlación verificadas.",
    report.reportId
  );
} finally {
  exec("rabbitmq", "rabbitmqctl", "start_app");
}
const condition = " where id='" + event.id + "'";
await until(
  () =>
    sql("select state from audit_outbox" + condition) === "PUBLISHED" &&
    sql("select count(*) from audit_events" + condition, true) === "1"
);
const query = "?reportId=" + report.reportId;
for (const { accessToken } of [admin, auditor]) {
  const detail = await request(audit + "/audit-events/" + event.id, accessToken);
  for (const [key, value] of Object.entries(event)) if (value != null) assert.deepEqual(detail[key], value);
  assert.equal((await request(audit + "/audit-events" + query, accessToken)).data[0].id, event.id);
  assert.equal((await request(audit + "/audit-statistics" + query, accessToken)).totalEvents, 1);
}
for (const user of [operator, citizen]) await request(audit + "/audit-events", user.accessToken, null, 403);
const history = "/reports/" + report.reportId + "/history";
await request(audit + history, auditor.accessToken, null, 404);
const item = (await request(audit + history, citizen.accessToken)).data[0];
assert.equal(item.id, event.id);
assert.equal(item.eventType, "CREATED");
console.log("Recuperación, persistencia, permisos, estadísticas e historial correctos.", event.id);

// El mensaje queda en la cola mientras no hay consumidor. Al arrancar, la ingesta
// no debe necesitar ni el backend ni una decisión de permisos almacenada.
let queuedId;
try {
  compose(["stop", "audit-service"]);
  const queued = await request(
    backend + "/reports",
    citizen.accessToken,
    {
      title: "Baldosa suelta",
      description: "Ensayo de independencia de ingesta",
      coordinates: { latitude: 36.71, longitude: -4.41 },
    },
    201
  );
  queuedId = uuid(
    sql("select id from audit_outbox where payload::jsonb->>'reportId'='" + uuid(queued.reportId) + "'")
  );
  const predicate = " where id='" + queuedId + "'";
  await until(() => sql("select state from audit_outbox" + predicate) === "PUBLISHED");
  assert.equal(sql("select count(*) from audit_events" + predicate, true), "0");
  compose(["stop", "backend"]);
  compose(["start", "audit-service"]);
  await until(() => sql("select count(*) from audit_events" + predicate, true) === "1");
  await request(audit + "/audit-events/" + queuedId, admin.accessToken, null, 503);
} finally {
  compose(["start", "backend", "audit-service"]);
}
await until(async () => {
  try {
    return (await fetch(backend + "/users/me", { signal: AbortSignal.timeout(2000) })).status === 401;
  } catch {
    return false;
  }
});
// Esperar la recuperación efectiva de la autorización delegada.
await until(async () => {
  const res = await fetch(audit + "/audit-events/" + queuedId, {
    signal: AbortSignal.timeout(10000),
    headers: {
      authorization: "Bearer " + admin.accessToken,
    },
  });

  if (res.status === 503) {
    await res.text();
    return false;
  }

  assert.equal(res.status, 200);
  assert.equal((await res.json()).id, queuedId);
  return true;
});
console.log("Ingesta sin backend, 503 y recuperación tras reinicio verificados.", queuedId);
