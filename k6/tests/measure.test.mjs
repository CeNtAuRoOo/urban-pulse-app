import { test } from "node:test";
import assert from "node:assert/strict";
import { differences, remoteWrite, serverSample } from "../observability.mjs";
import { measure } from "../measure.mjs";

const point = (metric, value, operation = "mine", traffic = "nominal") => ({
  type: "Point", metric, data: { time: "2026-01-01T10:00:00Z", value, tags: { traffic, operation } },
});
const sample = (name, count) => Array.from({ length: count }, (_, i) => [
  point("http_reqs", 1, name), point("http_req_duration", i + 1, name),
  point("http_req_failed", 0, name), point("semantic_failures", 0, name),
  point("checks", 1, name), point("iterations", 1, name), point("iteration_duration", 1000, name),
]).flat();
const plan = { mine: { exact: 100 }, detail: { minimum: 100 } };

test("Una operación omitida o abreviada no acredita la mezcla ni las colas", () => {
  for (const count of [0, 1, 99]) {
    const report = measure([...sample("mine", 100), ...sample("detail", count),
      point("http_reqs", 1, "detail", "preflight")], plan);
    assert.deepEqual(report.problems, ["Muestra inválida en detail"]);
    assert.equal(report.operations[1].p99ms, null);
  }
});

test("El informe señala fallos concentrados y descartes aunque el global sea pequeño", () => {
  const raw = [...sample("mine", 100), ...sample("detail", 100)];
  const report = measure(raw, plan);
  assert.deepEqual(report.problems, []);
  assert.equal(report.requestsPerSecond, 200);
  assert.equal(report.operations[0].p50ms, 50.5);
  assert.equal(report.operations[0].p95ms, 95.05);
  assert.equal(report.operations[0].p99ms, 99.01);
  raw.find(p => p.metric === "http_req_failed" && p.data.tags.operation === "detail").data.value = 1;
  raw.push(point("dropped_iterations", 2));
  const failed = measure(raw, plan);
  assert.equal(failed.operations[0].httpErrorRate, 0);
  assert.equal(failed.operations[1].httpErrorRate, .01);
  assert.deepEqual(failed.problems, ["Iteraciones descartadas", "Fallos en detail"]);
});

test("Remote Write admite solo puertos locales y etiquetas acotadas", () => {
  const { args, env } = remoteWrite(49371, "base-2");
  assert.equal(env.K6_PROMETHEUS_RW_SERVER_URL, "http://127.0.0.1:49371/api/v1/write");
  assert.ok(args.includes("run=base-2"));
  for (const port of ["https://example.invalid", "9000@other", -1, 0, 65536, 7.5]) {
    assert.throws(() => remoteWrite(port, "base-2"));
  }
  assert.throws(() => remoteWrite(49371, "1234/another"));
});

test("la evidencia conserva diferencias de servidor por separado y detecta reinicios", () => {
  const previous = { at: { backend: 5, "audit-service": 6 }, http: { backend: 1 }, seconds: { backend: .5 },
    errors: {}, internal: {}, started: { backend: 1, "audit-service": 2 }, heap: { backend: 10, "audit-service": 20 }, phases: [] };
  const current = { ...previous, at: { backend: 15, "audit-service": 16 }, http: { backend: 3 },
    seconds: { backend: 1.5 }, internal: { backend: 4 },
    phases: [{ metric: { service: "backend", operation: "broker_confirm", outcome: "ack" }, value: [15, "2"] }] };
  const result = differences(previous, current);
  assert.equal(result.backend.publicRequests, 2);
  assert.equal(result.backend.publicMeanMs, 500);
  assert.equal(result.backend.internalRequests, 4);
  assert.equal(result.backend.operations["broker_confirm.ack"], 2);
  assert.equal(result["audit-service"].publicMeanMs, null);
  assert.throws(() => differences(previous, { ...current, http: { backend: 0 } }));
  assert.throws(() => differences(previous, { ...current, started: { ...current.started, backend: 9 } }));
});

test("las lecturas breves esperan la marca del scrape original y comparten el mismo corte", async t => {
  let sampled = 0;
  t.mock.method(globalThis, "fetch", async url => {
    const params = new URL(url).searchParams;
    const expression = params.get("query");
    const result = values => Response.json({ status: "success", data: { result: values } });
    if (expression === "time()") return result([100, "100"]);
    if (expression.startsWith("timestamp")) {
      assert.equal(expression, 'timestamp(up{job="urbanpulse"}) and (up{job="urbanpulse"} == 1)');
      return result(["backend", "audit-service"].map((service, i) =>
        ({ metric: { service }, value: [105, String(102 + i)] })));
    }
    assert.equal(params.get("time"), "105");
    sampled++;
    return result([]);
  });
  const result = await serverSample(50001);
  assert.deepEqual(result.at, { backend: 102, "audit-service": 103 });
  assert.equal(sampled, 7);
});
