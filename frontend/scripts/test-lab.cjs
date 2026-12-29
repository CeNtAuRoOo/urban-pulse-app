// Estas pruebas escriben en el laboratorio. Rechazar otros destinos antes de leer el buzón o enviar datos.
const assert = require("node:assert/strict");
const { execFileSync } = require("node:child_process");
const { setTimeout: pause } = require("node:timers/promises");
const settings = require("./load-source.cjs");
const { DEMO_TEST_PASSWORD: secret, MAILPIT_URL } = settings;
const project = process.env.UP_INTEGRATION_PROJECT || "urban-pulse-integration-context";
assert.match(project, /^(?:urban-pulse-integration-context|up-context-[a-z0-9]{8,32})$/);
const web = "http://localhost:8888";

function checkLab() {
  assert.equal(settings.EXPO_PUBLIC_API_URL, "http://localhost:8080");
  assert.equal(settings.EXPO_PUBLIC_AUDIT_API_URL, "http://localhost:8081");
  assert.equal(settings.EXPO_PUBLIC_CONTEXT_API_URL, "http://localhost:8083");
  assert.equal(MAILPIT_URL, "http://127.0.0.1:9999");
  assert.ok(secret, "Falta la contraseña sintética del seed.");
  const docker = (...args) => execFileSync("docker", args, { encoding: "utf8" }).trim();
  const host =
    process.env.DOCKER_HOST || docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}");
  assert.match(host, /^(?:npipe|unix):\/\//, "Se requiere un Docker local.");
  const rows = docker(
    "ps",
    "-a",
    "--filter",
    "label=com.docker.compose.project=" + project,
    "--format",
    '{{.Label "com.docker.compose.service"}} {{.Status}} {{.Ports}}'
  ).split(/\r?\n/);
  for (const [name, port, inside] of [
    ["backend", 8080, 8080],
    ["audit-service", 8081, 8081],
    ["urban-context-service", 8083, 8083],
    ["mailpit", 9999, 8025],
  ]) {
    assert.ok(
      rows.some(
        (row) =>
          row.startsWith(name + " ") &&
          row.includes("(healthy)") &&
          row.includes("127.0.0.1:" + port + "->" + inside + "/tcp")
      ),
      "Falta " + name + " en el laboratorio integrado."
    );
  }
  assert.ok(
    rows.some((row) => row.startsWith("db-seed Exited (0)")),
    "Se requiere integration con -Seed."
  );
}

async function emailCode(email, kind, previous) {
  const pattern = kind === "verify" ? /\b\d{8}\b/ : /(?<![\w-])[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048](?![\w-])/;
  async function mail(path) {
    const res = await fetch(MAILPIT_URL + "/api/v1/" + path, {
      redirect: "error",
      signal: AbortSignal.timeout(8000),
    });
    assert.equal(res.status, 200);
    return res.json();
  }
  for (let retry = 0; retry < 30; retry++) {
    const inbox = await mail("messages");
    for (const entry of inbox.messages || []) {
      if (!entry.To?.some((to) => to.Address === email)) continue;
      const message = await mail("message/" + encodeURIComponent(entry.ID));
      const match = message.Text?.match(pattern);
      if (match && match[0] !== previous) return match[0];
    }
    await pause(500);
  }
  throw new Error("No llegó el correo esperado a Mailpit.");
}

module.exports = { checkLab, emailCode, pause, secret, web };
