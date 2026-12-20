import { test } from "node:test";
import assert from "node:assert/strict";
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
  assert.equal(report.operations[0].p95ms, 95.05);
  assert.equal(report.operations[0].p99ms, 99.01);
  raw.find(p => p.metric === "http_req_failed" && p.data.tags.operation === "detail").data.value = 1;
  raw.push(point("dropped_iterations", 2));
  const failed = measure(raw, plan);
  assert.equal(failed.operations[0].httpErrorRate, 0);
  assert.equal(failed.operations[1].httpErrorRate, .01);
  assert.deepEqual(failed.problems, ["Iteraciones descartadas", "Fallos en detail"]);
});
