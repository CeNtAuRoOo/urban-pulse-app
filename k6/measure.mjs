// Muestras del exportador JSON de k6. Se excluyen preparación y diagnósticos.
function percentile(sorted, fraction) {
  if (sorted.length < 100) return null;
  const x = fraction * (sorted.length - 1);
  const a = sorted[Math.floor(x)];
  return +(a + (x % 1) * (sorted[Math.ceil(x)] - a)).toFixed(3);
}

export function measure(points, expected, audit = false) {
  const routes = new Map(Object.keys(expected).map(name => [name, {
    name, latency: [], requests: 0, results: 0, httpErrors: 0, validations: 0, invalid: 0,
  }]));
  const problems = [];
  let iterations = 0, dropped = 0, checks = 0, failedChecks = 0, completed = 0;
  let start = Infinity, end = -Infinity;
  for (const { type, metric, data } of points) {
    if (type !== "Point") continue;
    const { value, tags, time } = data;
    if (metric === "dropped_iterations") dropped += value;
    if (metric === "iterations") iterations += value;
    if (metric === "audit_completed") completed += value;
    if (metric === "iteration_duration") {
      const ms = Date.parse(time);
      start = Math.min(start, ms - value);
      end = Math.max(end, ms);
    }
    if (metric === "checks" && (audit || tags.traffic === "nominal")) {
      checks++;
      if (value === 0) failedChecks++;
    }
    if (tags?.traffic !== "nominal") continue;
    const row = routes.get(tags.operation);
    if (!row) {
      if (metric === "http_reqs") problems.push("Operación inesperada " + tags.operation);
      continue;
    }
    switch (metric) {
      case "http_req_duration": row.latency.push(value); break;
      case "http_reqs": row.requests += value; break;
      case "http_req_failed": row.results++; row.httpErrors += value; break;
      case "semantic_failures": row.validations++; row.invalid += value; break;
    }
  }
  const elapsed = (end - start) / 1000;
  if (!Number.isFinite(elapsed) || elapsed <= 0 || !iterations) problems.push("Sin iteraciones completas");
  if (dropped) problems.push("Iteraciones descartadas");
  if (!checks || failedChecks) problems.push("Checks fallidos o ausentes");
  if (audit && completed !== 1) problems.push("Auditoría incompleta");
  const operations = Array.from(routes.values(), row => {
    const { name, latency, requests, results, httpErrors, validations, invalid } = row;
    const { minimum = 1, exact } = expected[name];
    if (requests < minimum || (exact !== undefined && requests !== exact) || results !== requests ||
        latency.length !== requests || (!audit && validations !== requests)) problems.push("Muestra inválida en " + name);
    if (httpErrors || invalid) problems.push("Fallos en " + name);
    latency.sort((a, b) => a - b);
    return { name, requests, httpErrors, invalid: audit ? null : invalid,
      httpErrorRate: requests ? httpErrors / requests : null, semanticErrorRate: validations ? invalid / validations : null,
      p50ms: percentile(latency, .50), p95ms: percentile(latency, .95), p99ms: percentile(latency, .99) };
  });
  const requests = operations.reduce((n, row) => n + row.requests, 0);
  return { requests, iterations, dropped, checks, failedChecks, elapsedSeconds: +elapsed.toFixed(3),
    requestsPerSecond: elapsed > 0 ? +(requests / elapsed).toFixed(3) : null, operations, problems };
}
