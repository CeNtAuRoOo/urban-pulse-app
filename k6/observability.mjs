// Evidencia acotada de una ventana entre dos recogidas. No se exportan etiquetas libres ni cuerpos.
import assert from "node:assert/strict";
import { until } from "../tools/integration/lab.mjs";
import { localUrl, query } from "../tools/integration/monitoring.mjs";

const services = ["backend", "audit-service"];

export function remoteWrite(port, name) {
  assert.match(name, /^[a-z][a-z0-9-]{0,20}$/);
  return {
    args: ["--out", "experimental-prometheus-rw", "--tag", "run=" + name],
    env: {
      K6_PROMETHEUS_RW_SERVER_URL: localUrl(port) + "/api/v1/write",
      K6_PROMETHEUS_RW_PUSH_INTERVAL: "1s",
      K6_PROMETHEUS_RW_TREND_STATS: "p(50),p(95),p(99)",
    },
  };
}

const sample = row => Number(row.value[1]);
const byService = rows => Object.fromEntries(rows.map(row => [row.metric.service, sample(row)]));

export async function serverSample(port) {
  // El reloj es el de Prometheus. Esperar una recogida nueva en ambos lados del ensayo
  // separa login y sondas de los contadores sin añadir tiempo a ninguna iteración.
  const instant = (await query(port, "time()"))[1];
  let at, cutoff;
  await until(async () => {
    // Comparar antes de timestamp() sustituiría la marca de recogida por la de evaluación.
    const up = 'up{job="urbanpulse"}';
    const rows = await query(port, "timestamp(" + up + ") and (" + up + " == 1)");
    at = byService(rows);
    cutoff = rows[0]?.value[0];
    return services.every(name => at[name] > Number(instant));
  }, "una nueva muestra de ambos servidores", 20);
  const scope = '{job="urbanpulse",uri=~"/api/v1/.*"}';
  const [http, seconds, errors, internal, heap, started, phases] = await Promise.all([
    "sum by (service) (http_server_requests_seconds_count" + scope + ")",
    "sum by (service) (http_server_requests_seconds_sum" + scope + ")",
    'sum by (service) (http_server_requests_seconds_count{job="urbanpulse",uri=~"/api/v1/.*",status=~"5.."})',
    'sum by (service) (http_server_requests_seconds_count{job="urbanpulse",uri=~"/internal/v1/.*"})',
    'sum by (service) (jvm_memory_used_bytes{job="urbanpulse",area="heap"})',
    'process_start_time_seconds{job="urbanpulse"}',
    'sum by (service, operation, outcome) (urbanpulse_operation_seconds_count{job="urbanpulse"})',
  ].map(expression => query(port, expression, cutoff)));
  return { at, http: byService(http), seconds: byService(seconds), errors: byService(errors),
    internal: byService(internal), heap: byService(heap), started: byService(started), phases };
}

function phases(rows, service) {
  return Object.fromEntries(rows.filter(row => row.metric.service === service).map(row => {
    const { operation, outcome } = row.metric;
    assert.ok([operation, outcome].every(x => /^[a-z_]{1,48}$/.test(x)));
    return [operation + "." + outcome, sample(row)];
  }));
}

export function differences(before, after) {
  return Object.fromEntries(services.map(name => {
    const delta = key => (after[key][name] ?? 0) - (before[key][name] ?? 0);
    const previous = phases(before.phases, name);
    const operations = Object.entries(phases(after.phases, name))
      .map(([key, n]) => [key, n - (previous[key] ?? 0)]).filter(([, n]) => n);
    assert.ok(after.at[name] > before.at[name] && after.heap[name] > 0);
    assert.ok(before.started[name] > 0 && before.started[name] === after.started[name],
      "El servidor se reinició durante el ensayo.");
    assert.ok(["http", "seconds", "errors", "internal"].every(key => delta(key) >= 0)
      && operations.every(([, n]) => n > 0), "Contadores reiniciados dentro del ensayo.");
    const requests = delta("http");
    return [name, { from: new Date(before.at[name] * 1000).toISOString(),
      through: new Date(after.at[name] * 1000).toISOString(), publicRequests: requests,
      publicMeanMs: requests ? +(delta("seconds") * 1000 / requests).toFixed(3) : null,
      public5xx: delta("errors"), internalRequests: delta("internal"), heapBytes: after.heap[name],
      operations: Object.fromEntries(operations) }];
  }));
}

export async function evidence(port, name, measured, before) {
  const selector = '{traffic="nominal",run="' + name + '"}';
  let requests;
  await until(async () => {
    const [row] = await query(port, "sum(k6_http_reqs_total" + selector + ")");
    requests = row && sample(row);
    return requests === measured.requests;
  }, "Remote Write y recuento nominal", 15);
  const [failures, checks, durations] = await Promise.all([
    "max(k6_http_req_failed_rate" + selector + ")",
    "min(k6_checks_rate" + selector + ")",
    "count by (operation) (k6_http_req_duration_p95" + selector + ")",
  ].map(expression => query(port, expression)));
  assert.equal(sample(failures[0]), 0);
  assert.equal(sample(checks[0]), 1);
  assert.deepEqual(durations.map(row => row.metric.operation).sort(), measured.operations.map(op => op.name).sort());
  const server = differences(before, await serverSample(port));
  assert.ok(server.backend.publicRequests + server["audit-service"].publicRequests > 0,
    "No se observó tráfico público de servidor.");
  return { remoteWriteRequests: requests, server };
}
