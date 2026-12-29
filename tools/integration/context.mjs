// Proyecto efímero, sin publicar puertos y con configuración exclusivamente sintética.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { childEnvironment, requireLocal } from "./lab.mjs";

const mode = process.argv[2];
assert.ok(["unit", "integration", "all"].includes(mode));
const project = "up-context-test-" + randomBytes(8).toString("hex");
const env = childEnvironment();
const docker = (args, capture = false) => execFileSync("docker", args, {
  env, encoding: "utf8", stdio: capture ? "pipe" : "inherit", timeout: 900_000,
});
assert.ok(!process.env.DOCKER_HOST, "Desactiva DOCKER_HOST para usar el motor local.");
env.DOCKER_CONTEXT = docker(["context", "show"], true).trim();
requireLocal(docker(["context", "inspect", env.DOCKER_CONTEXT, "--format", "{{.Endpoints.docker.Host}}"], true).trim());
const compose = (...args) => docker(["compose", "-p", project, "-f", "compose.yaml",
  ...["compose", "backend.integration", "audit.integration", "urban-context-service.integration"]
    .flatMap(file => ["--env-file", "scripts/env/" + file + ".env"]),
  "--profile", "context-test", ...args]);
const test = (...args) => compose("run", "--rm", "--no-deps", "context-tests", ...args);
const label = "com.docker.compose.project=" + project;
const resources = () => ["volume", "network", "container"].flatMap(kind =>
  docker([kind, "ls", ...(kind === "container" ? ["-a"] : []), "-q", "--filter", "label=" + label], true)
    .split(/\s+/).filter(Boolean));
assert.equal(resources().length, 0);
try {
  compose("config", "--quiet");
  compose("build", "context-tests", "context-migrate");
  if (mode !== "integration") {
    test("ruff", "check", "--no-cache");
    test("ruff", "format", "--check", "--no-cache");
  }
  if (mode !== "unit") {
    compose("up", "--wait", "--wait-timeout", "120", "context-db");
    compose("run", "--rm", "--no-deps", "context-migrate");
    compose("run", "--rm", "--no-deps", "context-migrate", "alembic", "current", "--check-heads");
    // Misma imagen y misma cuenta limitada que el programador. No hay puertos publicados.
    compose("--profile", "integration", "run", "--rm", "--no-deps", "context-ingest",
      "python", "-m", "urban_context_service.ingestion", "once");
    // Al reiniciar sobre la base ya poblada, Alembic debe reconocer la revisión instalada.
    compose("run", "--rm", "--no-deps", "context-migrate");
  }
  test("pytest", "-p", "no:cacheprovider", ...(mode === "all" ? [] : ["-m", mode === "unit" ? "not postgis" : "postgis"]));
} finally {
  compose("down", "--volumes", "--rmi", "local");
  assert.equal(resources().length, 0);
}
