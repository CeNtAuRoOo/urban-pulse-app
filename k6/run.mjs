import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { once } from "node:events";
import { randomUUID } from "node:crypto";
import { closeSync, existsSync, mkdirSync, openSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { childEnvironment, withLab } from "../tools/integration/lab.mjs";
import { drain, seedTwice } from "../tools/integration/reconcile.mjs";
import { acceptance, corrected, incidentId, ranking, reportId, routed } from "./lib/fixtures.js";
import { compareDashboard, cacheCounters } from "./dashboard.mjs";
import { measure } from "./measure.mjs";
import { plan } from "./plan.mjs";
import { evidence, remoteWrite, serverSample } from "./observability.mjs";

const args = process.argv.slice(2);
const observability = args.at(-1) === "--observability";
if (observability) args.pop();
const [mode = "acceptance", selection] = args;
assert.ok(args.length <= 2, "Uso: scripts/k6.ps1 -Suite o -Scenario [-Observability]");
const selected = plan(mode, selection);
const env = childEnvironment();
const run = (binary, args) => execFileSync(binary, args, { env, encoding: "utf8" }).trim();
const version = run("k6", ["version"]);
assert.match(version, /\bv(?:1\.4\.2|2\.4\.0)\b/);
const head = run("git", ["rev-parse", "HEAD"]);
const edited = !!run("git", ["status", "--porcelain", "--", "backend", "audit-service", "k6",
  "compose.yaml", "compose.observability.yaml", "observability", "scripts/k6.ps1", "scripts/lib/common.ps1",
  "scripts/env", "tools/integration"]);
execFileSync(process.execPath, ["--experimental-vm-modules", "--test", "k6/tests/offline.test.mjs",
  "k6/tests/measure.test.mjs", "k6/tests/plan.test.mjs"], { env, stdio: "inherit" });

const config = {
  K6_ENVIRONMENT: "isolated-test", CHECK_RATE: "1", ERROR_RATE: "0.01", HTTP_TIMEOUT_SECONDS: "10",
  PAGE: "1", PAGE_SIZE: "20", REPORT_STATUS: "REPORTED", CITIZEN_REPORT_ID: corrected,
  CITIZEN_INCIDENT_ID: incidentId("403"), OPERATOR_REPORT_ID: routed, OPERATOR_INCIDENT_ID: incidentId("401"),
};
const directory = resolve("k6/results", new Date().toISOString().replaceAll(":", "-"));
mkdirSync(directory, { recursive: true });
console.log("Resultados locales", directory);
const results = [];
const one = names => Object.fromEntries(names.split(" ").map(name => [name, { exact: 1 }]));
const mix = ["mine", "detail", "history", "categories", "departments", "staff_list"];
const ratios = { CITIZEN: [40, 30, 15, 10, 5, 0], OPERATOR: [25, 25, 15, 10, 5, 20] };

function index() {
  const links = name => ["html", "json", "log", "summary.json"].map(ext => name + "." + ext)
    .filter(file => existsSync(resolve(directory, file))).map(file =>
      '<a href="' + file + '">' + file + "</a>").join(" · ");
  const lines = results.map(row => "<tr><td>" + row.name + "</td><td>" + (row.ok ? "OK" : "Fallo") +
    "</td><td>" + row.requests + "</td><td>" + links(row.name) + "</td></tr>");
  writeFileSync(resolve(directory, "index.html"), '<!doctype html><html lang="es"><meta charset="utf-8">' +
    "<title>UrbanPulse · k6</title><h1>Resultados locales · " + mode + "</h1><p>" + head + (edited ? " con cambios" : "") +
    "</p><table><thead><tr><th>Ensayo</th><th>Resultado</th><th>Peticiones</th><th>Evidencia</th></tr></thead>" +
    "<tbody>" + lines.join("\n") + "</tbody></table></html>\n");
  writeFileSync(resolve(directory, "index.csv"), "name,exit,ok,requests,checks,failedChecks,dropped,requestsPerSecond\n" +
    results.map(r => [r.name, r.exit, r.ok, r.requests, r.checks, r.failedChecks, r.dropped, r.requestsPerSecond]
      .join(",")).join("\n") + "\n");
}

async function token(lab, role) {
  await lab.ready(true);
  const api = lab.backend + "/api/v1";
  const request = async (path, options) => {
    const response = await fetch(api + path, { ...options, headers: { ...options.headers, Connection: "close" },
      redirect: "error", signal: AbortSignal.timeout(10000) });
    assert.equal(response.status, 200, path + " de " + role);
    return response.json();
  };
  const session = await request("/auth/login", { method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: "k6." + role.toLowerCase() + "@urbanpulse.test", password: "demo-password" }) });
  assert.ok(session.accessToken);
  const headers = { Authorization: "Bearer " + session.accessToken };
  const profile = await request("/users/me", { headers });
  const staff = role === "OPERATOR";
  assert.ok(profile.active && profile.emailVerified && profile.id === reportId(staff ? "003" : "001"));
  assert.deepEqual(profile.roles, staff ? ["CITIZEN", "OPERATOR"] : ["CITIZEN"]);
  if (staff) {
    const actual = await request("/reports/" + routed, { headers });
    const example = JSON.parse(readFileSync("k6/fixtures/report-routed.json", "utf8"));
    for (const key of ["createdAt", "updatedAt", "associatedAt"]) {
      assert.ok(Number.isFinite(Date.parse(actual[key])));
      actual[key] = example[key];
    }
    assert.deepEqual(actual, example, "El ejemplo saneado difiere del detalle del seed.");
  }
  return session.accessToken;
}

await withLab(async lab => {
  await seedTwice(lab);
  const fixture = lab.sql("select count(*) from audit_outbox");
  const baseline = { head, edited, version, mode, observability, selected: [...selected], fixture, ingestion: "drained", project: lab.project,
    docker: run("docker", ["info", "--format", "{{.ServerVersion}} {{.OSType}} {{.NCPU}} CPU {{.MemTotal}} bytes"]),
    backend: lab.inspect("backend").Image, audit: lab.inspect("audit-service").Image };
  const settings = { ...config, BASE_URL: lab.backend, AUDIT_BASE_URL: lab.audit, K6_PROJECT: lab.project };
  const tokens = {};
  async function scenario(name, script, role, expected, extra = {}) {
    if (!selected.has(name)) return;
    if (role && !tokens[role]) tokens[role] = await token(lab, role);
    await lab.ready(true);
    const output = observability ? remoteWrite(lab.prometheusPort, name) : { args: [], env: {} };
    const before = observability && await serverSample(lab.prometheusPort);
    console.log("Ensayo", name);
    const file = resolve(directory, name);
    const log = openSync(file + ".log", "w");
    const options = { ...settings, ...(role ? { ACTOR: role } : {}), ...extra };
    let exit;
    try {
      const child = spawn("k6", ["run", "--quiet", "--no-color", "--config", "k6/isolated.json",
        "--out", "json=" + file + ".json", ...output.args, "k6/scenarios/" + script + ".js"], {
        env: { ...env, ...options, ...output.env, ...(role ? { [role + "_TOKEN"]: tokens[role] } : {}),
          K6_WEB_DASHBOARD: "true", K6_WEB_DASHBOARD_PORT: "-1", K6_WEB_DASHBOARD_EXPORT: file + ".html",
          K6_WEB_DASHBOARD_PERIOD: script.startsWith("smoke-") ? "50ms" : "1s" },
        stdio: ["ignore", log, log], timeout: 1_200_000,
      });
      [exit] = await once(child, "close");
    } finally { closeSync(log); }
    const raw = existsSync(file + ".json") ? readFileSync(file + ".json", "utf8") : "";
    const points = raw.split(/\r?\n/).filter(Boolean).map(line => JSON.parse(line));
    const metrics = measure(points, expected, script === "smoke-audit");
    if (observability && exit === 0 && !metrics.problems.length) {
      try {
        metrics.observation = await evidence(lab.prometheusPort, name, metrics, before);
      } catch (error) {
        console.error("Fallo al contrastar la telemetría", error);
        metrics.problems.push("Recepción incompleta o incoherente en Prometheus");
      }
    }
    if (mode === "dashboard" && observability && metrics.observation) {
      metrics.cache = await cacheCounters(lab.prometheusPort);
      const loads = metrics.observation.server.backend.operations["dashboard_query.success"];
      if (name === "cache-off") {
        assert.equal(loads, metrics.requests);
        assert.equal(metrics.cache.bypass, metrics.requests);
        assert.equal(metrics.cache.size, 0);
      } else {
        assert.ok(metrics.cache.hit > 0 && metrics.cache.miss >= 4);
        assert.equal(metrics.cache.hit + metrics.cache.miss, metrics.requests);
        assert.equal(loads, metrics.cache.miss);
      }
    }
    const ok = exit === 0 && !metrics.problems.length;
    const record = { name, script, exit, ok, ...baseline, options, expected, ...metrics,
      ...(options.READ_PROFILE === "acceptance" ? { scenario: acceptance } : {}) };
    writeFileSync(file + ".summary.json", JSON.stringify(record, null, 2) + "\n");
    results.push(record);
    index();
    console.log(name, exit, metrics.requests, "peticiones,", metrics.checks, "checks,", metrics.problems);
    assert.ok(ok, "Revisa " + file + ".log y su resumen.");
  }

  if (mode === "dashboard") {
    await compareDashboard(lab, scenario, () => tokens.OPERATOR);
    assert.equal(lab.sql("select count(*) from audit_outbox"), fixture);
    return;
  }
  const smoke = one("profile memberships categories departments mine detail history review_outcome map");
  await scenario("citizen", "smoke-read", "CITIZEN", smoke);
  await scenario("operator", "smoke-read", "OPERATOR", { ...smoke, ...one("staff_list") });
  await scenario("audit", "smoke-audit", null, {
    ...one("login_citizen login_operator login_admin login_auditor profile mine history history_forbidden"),
    ...Object.fromEntries(["audit_events", "audit_statistics", "audit_detail", "events_forbidden"]
      .map(name => [name, { exact: 2 }])),
  });
  const short = { DURATION_SECONDS: "10" };
  await scenario("map", "map-read", "CITIZEN", { map: {} }, short);
  await scenario("processing", "staff-read", "OPERATOR",
    { reviews: {}, priority_decisions: {}, information_responses: {}, review_outcome: {} },
    { ...short, STAFF_FLOW: "processing" });
  await scenario("duplicates", "staff-read", "OPERATOR", { duplicate_candidates: {} },
    { ...short, STAFF_FLOW: "duplicates", OPERATOR_REPORT_ID: ranking.source, OPERATOR_INCIDENT_ID: ranking.incident,
      DUPLICATE_CANDIDATE_ID: ranking.candidate });

  if (mode === "acceptance" || mode === "partial") {
    for (const [name, role] of [["base-1", "CITIZEN"], ["base-2", "CITIZEN"], ["management", "OPERATOR"]]) {
      const weights = ratios[role];
      const expected = Object.fromEntries(mix.map((op, i) => [op, { minimum: 100, exact: weights[i] * acceptance.vus * acceptance.iterations / 100 }])
        .filter(([, row]) => row.exact));
      await scenario(name, "read", role, expected, { READ_PROFILE: "acceptance", PAUSE_SECONDS: "0.5",
        READ_WEIGHTS: weights.join(",") });
    }
    await scenario("arrival", "arrival-rate-read", "CITIZEN", { mine: { minimum: 120 } },
      { RATE: "4", DURATION_SECONDS: "30", PREALLOCATED_VUS: "2", MAX_VUS: "5" });
  } else if (mode !== "smoke") {
    for (const kind of selected) {
      await scenario(kind, "read", "CITIZEN", { mine: {}, detail: {}, history: {}, categories: {}, departments: {} },
        { READ_PROFILE: kind, K6_ALLOW_HEAVY: "1", READ_WEIGHTS: ratios.CITIZEN.join(",") });
    }
  }

  if (!selected.has("write")) {
    assert.equal(lab.sql("select count(*) from reports"), "10000");
    assert.equal(lab.sql("select count(*) from audit_outbox"), fixture);
    return;
  }
  const runId = randomUUID();
  await scenario("write", "smoke-incidents-write", "CITIZEN", { ...one("create detail patch"), history: {} },
    { K6_ENABLE_WRITES: "1", RUN_ID: runId, CATEGORY_ID: reportId("104") });
  await drain(lab);
  assert.equal(lab.sql("select count(*) from reports"), "10001");
  assert.equal(lab.sql("select count(*) from audit_outbox"), String(Number(fixture) + 3));
  assert.equal(lab.sql("select count(*) from reports where title='Prueba k6 " + runId +
    "-1-0' and version=1 and reporter_user_id='" + reportId("001") + "'"), "1");
  console.log("Verificados un alta, una corrección y sus tres hechos.");
}, { observability });
