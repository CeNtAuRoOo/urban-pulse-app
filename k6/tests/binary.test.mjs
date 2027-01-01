// Prueba de proceso con dos puertos efímeros y respuestas sintéticas. No precisa Docker.
import assert from "node:assert/strict";
import { execFile, execFileSync } from "node:child_process";
import { createServer } from "node:http";
import { test } from "node:test";
import { setTimeout as wait } from "node:timers/promises";
import { childEnvironment } from "../../tools/integration/lab.mjs";
import { auditResponse, me, page } from "./mock-audit.mjs";
import { syntheticToken } from "./harness.mjs";

const env = { ...childEnvironment(), K6_ENVIRONMENT: "isolated-test", K6_NO_USAGE_REPORT: "true",
  K6_PROJECT: "up-audit-check-0000000000000000", K6_NO_COLOR: "true" };
const version = execFileSync("k6", ["version"], { env, encoding: "utf8" });
assert.match(version, /\bv(?:1\.4\.2|2\.4\.0)\b/);

async function local(t, receive) {
  const server = createServer(receive);
  await new Promise((ok, fail) => server.once("error", fail).listen(0, "127.0.0.1", ok));
  t.after(() => server.close());
  return "http://127.0.0.1:" + server.address().port;
}

function run(script, settings) {
  return new Promise(resolve => execFile("k6", ["run", "--quiet", "--config", "k6/isolated.json", "k6/scenarios/" + script + ".js"],
    { env: { ...env, ...settings }, encoding: "utf8", timeout: 40_000 }, (error, out, err) =>
      resolve({ code: error?.code ?? (error ? -1 : 0), log: out + err })));
}

test("k6 devuelve 99 ante cada flujo roto, permite 403/404 previstos y llega al último check", async t => {
  let fault;
  let codes;
  const receive = async (request, res) => {
    let body = "";
    for await (const part of request) body += part;
    const value = auditResponse(fault, { url: "http://127.0.0.1" + request.url, body,
      params: { headers: { Authorization: request.headers.authorization } } });
    codes.push(value.status);
    res.writeHead(value.status, value.headers);
    try { res.end(JSON.stringify(value.json())); } catch { res.end("{"); }
  };
  const endpoints = { BASE_URL: await local(t, receive), AUDIT_BASE_URL: await local(t, receive) };
  for (fault of ["json", "empty", "token", "detail", null]) {
    codes = [];
    const result = await run("smoke-audit", endpoints);
    assert.equal(result.code, fault ? 99 : 0, result.log);
    assert.match(result.log, /audit_completed/);
    if (!fault) {
      assert.equal(codes.length, 16);
      assert.deepEqual(codes.filter(code => code >= 400), [404, 403, 403]);
    }
  }
});

test("Arrival sin VU disponibles pierde iteraciones aunque las respuestas son correctas", async t => {
  let replies = 0;
  const profile = me("citizen");
  const BASE_URL = await local(t, async (request, res) => {
    const mine = request.url.startsWith("/api/v1/reports/mine?");
    if (mine) {
      await wait(600);
      replies++;
    }
    res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
    res.end(JSON.stringify(mine ? page([]) : profile));
  });
  const result = await run("arrival-rate-read", { BASE_URL, AUDIT_BASE_URL: await local(t, () => assert.fail()),
    RATE: "5", DURATION_SECONDS: "10", PREALLOCATED_VUS: "1", MAX_VUS: "1",
    CHECK_RATE: "1", CITIZEN_TOKEN: syntheticToken(profile.id) });
  assert.equal(result.code, 99, result.log);
  assert.match(result.log, /dropped_iterations/);
  assert.match(result.log, /100\.00%/);
  assert.ok(replies > 1 && replies < 50);
});

test("El binario compara valores del panel sin depender del orden de las propiedades JSON", async t => {
  const profile = me("operator");
  let reads = 0;
  let change = false;
  const BASE_URL = await local(t, (request, res) => {
    res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
    if (request.url === "/api/v1/users/me") return res.end(JSON.stringify(profile));
    assert.match(request.url, /^\/api\/v1\/analytics\/statistics/);
    const total = 9999;
    const groups = [{ key: "PENDING", name: null, other: false, count: total }];
    const absent = [{ key: null, name: null, other: false, count: total }];
    const result = {
      calculatedAt: new Date().toISOString(), total, active: total, urgentActive: 0,
      byStatus: groups, byCategory: absent, byDepartment: absent, byPriority: absent,
      resolutionSample: 0, meanResolutionHours: null, createdDaily: [],
    };
    if (++reads > 4) {
      if (change) result.active--;
      return res.end(JSON.stringify(Object.fromEntries(Object.entries(result).reverse())));
    }
    res.end(JSON.stringify(result));
  });
  const settings = { BASE_URL, AUDIT_BASE_URL: await local(t, () => assert.fail()),
    OPERATOR_TOKEN: syntheticToken(profile.id) };
  for (change of [false, true]) {
    reads = 0;
    const result = await run("dashboard", settings);
    assert.equal(result.code, change ? 99 : 0, result.log);
    assert.equal(reads, 324);
  }
});
