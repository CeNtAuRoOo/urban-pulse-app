import { Counter, Rate } from "k6/metrics";
import { number } from "./config.js";

export const semanticFailures = new Rate("semantic_failures");
export const unexpectedResponses = new Counter("unexpected_responses");

// En aceptación los percentiles se miden y se publican junto al tamaño de la muestra.
// Un presupuesto explícito de latencia solo se aplica en una exploración.
export function optionsFor(scenarios, operations, extra = {}, { smoke = false, minimum = 1 } = {}) {
  const p95 = __ENV.P95_MS === undefined ? null : number("P95_MS", 500, 1, 60000);
  const errorRate = number("ERROR_RATE", 0.01, 0.000001, 1, false);
  const checkRate = number("CHECK_RATE", 0.99, 0, 1, false);
  const error = smoke ? "rate==0" : "rate<" + errorRate;
  const thresholds = { ...extra };
  for (const operation of [null, ...operations]) {
    const tags = "{traffic:nominal" + (operation ? ",operation:" + operation : "") + "}";
    thresholds["http_reqs" + tags] = ["count>=" + minimum];
    thresholds["http_req_failed" + tags] = [error];
    thresholds["semantic_failures" + tags] = [error];
    thresholds["checks" + tags] = [smoke ? "rate==1" : "rate>=" + checkRate];
    if (!smoke && p95 !== null) thresholds["http_req_duration" + tags] = ["p(95)<" + p95];
  }
  return {
    scenarios,
    thresholds,
    maxRedirects: 0,
    setupTimeout: "90s",
    // Excluir url evita UUID y queries dinámicas en las series exportadas.
    systemTags: ["status", "method", "name", "group", "check", "scenario", "expected_response", "error_code"],
    summaryTrendStats: ["avg", "min", "med", "max", "p(90)", "p(95)", "p(99)"],
  };
}
