import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { childEnvironment, until, withLab } from "./lab.mjs";

const [, , envFile, python] = process.argv;
assert.ok(envFile && python, "Usa scripts/test.ps1 -Target independent o indica archivo de entorno e intérprete con pika.");

async function verify(lab, fixture) {
  const request = async (path, status, token) => {
    const response = await fetch(lab.audit + path, { redirect: "error", signal: AbortSignal.timeout(15_000),
      headers: token ? { Authorization: "Bearer fixture-" + token } : {} });
    assert.equal(response.status, status, path + " devolvió " + response.status);
    const data = await response.json();
    if (path.startsWith("/actuator")) assert.equal(data.status, status === 200 ? "UP" : "DOWN");
    else if (status >= 400) assert.ok(data.code && data.requestId && data.status === status);
    return data;
  };
  const path = "/api/v1/audit-events";
  const history = "/api/v1/reports/019b0000-0000-7000-8000-000000000030/history";
  for (const [user, status] of [["admin", 200], ["auditor", 200], ["citizen", 403], ["invalid", 401]]) {
    await request(path, status, user);
  }
  await request(history, 200, "citizen");
  await request(history, 404, "auditor");
  // La sonda acredita actividad. El registro de ambos consumidores por cola puede terminar después.
  await until(() => {
    const queues = lab.exec("rabbitmq", "rabbitmqctl", "list_queues", "-p", "urbanpulse",
      "name", "messages", "consumers").split(/\r?\n/).map(line => line.trim().split(/\s+/));
    let ready = true;
    for (const name of ["urbanpulse.audit.v1", "urbanpulse.audit.v2", "urbanpulse.audit.dlq"]) {
      const row = queues.find(([queue]) => queue === name);
      assert.ok(row, "Falta la cola " + name);
      assert.equal(Number(row[1]), 0, "La cola debe partir vacía: " + name);
      const consumers = Number(row[2]);
      if (name.endsWith("dlq")) assert.equal(consumers, 0, name);
      else if (consumers !== 2) {
        console.log("Esperando consumidores", name, consumers, "de 2");
        ready = false;
      }
    }
    return ready;
  }, "los dos consumidores por versión", 30);
  const bytes = randomBytes(16);
  bytes.writeUIntBE(Date.now(), 0, 6);
  bytes[6] = (bytes[6] & 15) | 112;
  bytes[8] = (bytes[8] & 63) | 128;
  const id = bytes.toString("hex").replace(/^(.{8})(.{4})(.{4})(.{4})(.*)$/, "$1-$2-$3-$4-$5");
  const event = { ...JSON.parse(readFileSync("docs/events/examples/report-created.json")),
    id, occurredAt: new Date().toISOString(), summary: "Ensayo sintético sin el servicio de identidad" };

  lab.service("stop", "backend-fixture");
  const stopped = lab.inspect("backend-fixture").State;
  assert.equal(stopped.Running, false);
  assert.equal(stopped.ExitCode, 0, "El doble HTTP debe cerrar sin terminación forzada.");
  lab.service("restart", "audit-service");
  await until(() => lab.inspect("audit-service").State.Health.Status === "healthy", "reinicio del lector");
  await request("/actuator/health/liveness", 200);
  await request("/actuator/health/ingestion", 200);
  await request("/actuator/health/queries", 503);
  await request(path, 503, "admin");

  execFileSync(python, ["-B", "tools/rabbitmq/publish-fixture.py", "-"], {
    env: { ...childEnvironment(), RABBITMQ_HOST: "127.0.0.1", RABBITMQ_PORT: "5673", RABBITMQ_VHOST: "urbanpulse",
      RABBITMQ_PRODUCER_USER: fixture.RABBITMQ_PRODUCER_USER,
      RABBITMQ_PRODUCER_PASSWORD: fixture.RABBITMQ_PRODUCER_PASSWORD },
    input: JSON.stringify(event), timeout: 30_000,
  });
  await until(() => lab.sql("select count(*) from audit_events where id='" + id + "'", true) === "1",
    "persistencia sin dominio");
  lab.service("start", "backend-fixture");
  await lab.ready();
  const detail = await request(path + "/" + id, 200, "admin");
  for (const [key, value] of Object.entries(event)) assert.deepEqual(detail[key], value);
  console.log("Verificados autorización delegada, reinicio, recepción sin identidad y recuperación.");
}

await withLab(verify, { independent: true, envFile });
