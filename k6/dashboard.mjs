import assert from "node:assert/strict";
import { query } from "../tools/integration/monitoring.mjs";
import { selections } from "./lib/dashboard.js";

export async function cacheCounters(port) {
  const [rows, sizes] = await Promise.all([
    query(port, 'urbanpulse_dashboard_cache_total{service="backend"}'),
    query(port, 'urbanpulse_dashboard_cache_size{service="backend"}'),
  ]);
  assert.equal(sizes.length, 1);
  const size = Number(sizes[0].value[1]);
  assert.ok(Number.isInteger(size) && size >= 0 && size <= selections.length);
  return { size, ...Object.fromEntries(rows.map(row => [row.metric.result, Number(row.value[1])])) };
}

// Fuera de la ventana medida se cotejan las respuestas completas, salvo la marca de cálculo.
async function control(lab, token) {
  const get = async (path, credential = token) => {
    const response = await fetch(lab.backend + "/api/v1" + path, {
      headers: { Authorization: "Bearer " + credential }, redirect: "error", signal: AbortSignal.timeout(10000),
    });
    assert.equal(response.status, 200, path);
    return response.json();
  };
  const results = [];
  for (const filter of selections) {
    const { calculatedAt, ...stats } = await get("/analytics/statistics" + filter);
    assert.ok(Number.isFinite(Date.parse(calculatedAt)));
    const list = await get("/analytics/incidents" + filter);
    assert.equal(stats.total, list.pagination.totalItems);
    results.push(stats);
  }
  const session = await fetch(lab.backend + "/api/v1/auth/login", {
    method: "POST", headers: { "Content-Type": "application/json" }, redirect: "error",
    body: JSON.stringify({ email: "k6.technician@urbanpulse.test", password: "demo-password" }),
    signal: AbortSignal.timeout(10000),
  });
  assert.equal(session.status, 200);
  const { accessToken } = await session.json();
  const { calculatedAt, ...technical } = await get("/analytics/statistics", accessToken);
  const directory = await get("/analytics/incidents", accessToken);
  const area = await get("/map/incidents?scope=operational&minLat=36&minLon=-6&maxLat=38&maxLon=-3&zoom=8", accessToken);
  assert.ok(technical.total > 0 && technical.total < results[0].total);
  assert.equal(technical.total, directory.pagination.totalItems);
  assert.equal(technical.total, area.totalIncidents);
  return [...results, technical, area];
}

export async function compareDashboard(lab, scenario, credential) {
  const expected = { cold: { exact: 4 }, warmup: { exact: 20 }, statistics: { exact: 300 } };
  const samples = [];
  for (const enabled of [false, true]) {
    await lab.dashboardCache(enabled);
    await scenario(enabled ? "cache-on" : "cache-off", "dashboard", "OPERATOR", expected);
    samples.push(await control(lab, credential()));
  }
  assert.deepEqual(samples[1], samples[0]);
  console.log("Comprobadas equivalencia de agregados, paginación, ámbito técnico y mapa.");
}
