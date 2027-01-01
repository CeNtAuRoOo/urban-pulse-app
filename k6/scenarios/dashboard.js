import { actor } from "../lib/auth.js";
import { optionsFor } from "../lib/metrics.js";
import { preflight } from "../lib/reads.js";
import { request } from "../lib/http.js";
import { selections } from "../lib/dashboard.js";

const identity = actor(180, false, "OPERATOR");
const phases = ["cold", "warmup", "statistics"];
export const options = optionsFor(
  { dashboard: { executor: "per-vu-iterations", vus: 1, iterations: 324, maxDuration: "3m" } },
  phases,
  {},
  { smoke: true }
);

export function setup() {
  preflight(identity);
}

// response.json() puede entregar las propiedades de los objetos en otro orden.
// El orden de los grupos y de los días, en cambio, sí forma parte del resultado.
function ordered(_key, value) {
  if (value === null || typeof value !== "object" || Array.isArray(value)) return value;
  return Object.fromEntries(Object.keys(value).sort().map(key => [key, value[key]]));
}

const originals = {};
export default function () {
  const phase = __ITER < 4 ? phases[0] : __ITER < 24 ? phases[1] : phases[2];
  const query = selections[__ITER % selections.length];
  const path = "/analytics/statistics";
  request(identity, "GET", path + query, path, phase, (data) => {
    const { calculatedAt, ...stats } = data;
    if (!Number.isFinite(Date.parse(calculatedAt)) || (!query && stats.total !== 9999)) return false;
    for (const buckets of [stats.byStatus, stats.byPriority, stats.byDepartment, stats.byCategory]) {
      if (buckets.reduce((n, item) => n + item.count, 0) !== stats.total) return false;
    }
    const normalized = JSON.stringify(stats, ordered);
    if (__ITER < 4) originals[query] = normalized;
    return originals[query] === normalized;
  });
}
