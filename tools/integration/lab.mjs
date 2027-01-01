// Laboratorios locales de las dos imágenes y de auditoría independiente. No se admiten proyectos preexistentes.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { createServer, isIPv4 } from "node:net";
import { basename, resolve } from "node:path";
import { setTimeout as wait } from "node:timers/promises";
import { parseEnv } from "node:util";
import { checkMonitoringContainer, checkMonitoringModel, checkMonitoringSettings,
  localUrl, monitoringReady, monitors } from "./monitoring.mjs";

const projectLabel = "com.docker.compose.project";
const serviceLabel = "com.docker.compose.service";
const stores = {
  postgres: ["domain-data", "/var/lib/postgresql"],
  "audit-postgres": ["audit-data", "/var/lib/postgresql"],
  rabbitmq: ["rabbit-data", "/var/lib/rabbitmq"],
  prometheus: ["prometheus-data", "/prometheus"],
  grafana: ["grafana-data", "/var/lib/grafana"],
};
const local = "127.0.0.1";
const timeout = 45_000;
const prefix = "up-audit-check-";
const serviceNames = ({ independent, observability }) => ["audit-service", "audit-postgres", "rabbitmq", "rabbit-init",
  ...(independent ? ["backend-fixture"] : ["backend", "postgres", "mailpit"]), ...(observability ? monitors : [])];
// El perfil lab quita los puertos de infraestructura. Las funciones de prueba usan nombres lógicos.
const composeService = (independent, name) =>
  independent || ["backend", "postgres", "db-seed", ...monitors].includes(name) ? name : name + "-lab";
const publications = (lab) => lab.independent
  ? { "audit-service": { 8081: 8081 }, "backend-fixture": { 8082: 8082 },
      "audit-postgres": { 5432: 5433 }, rabbitmq: { 5672: 5673, 15672: 15673 } }
  : { backend: { 8080: lab.domainPort }, "audit-service": { 8181: lab.auditPort },
      ...(lab.observability ? { prometheus: { 9090: lab.prometheusPort }, grafana: { 3000: lab.grafanaPort } } : {}) };
const assertProject = name => assert.match(name, /^up-audit-check-[0-9a-f]{16}$/);
const versions = directory => readdirSync(directory).map(name => /^V(\d+)__.*\.sql$/.exec(name))
  .filter(Boolean).map(match => Number(match[1])).sort((a, b) => a - b).join(",");

export function requireLocal(endpoint, host) {
  assert.ok(!host && /^(unix:\/\/\/|npipe:\/\/\/\/\.\/pipe\/)/.test(endpoint), "Se necesita un motor Docker local.");
}

export async function until(check, label, seconds = 90) {
  const end = Date.now() + seconds * 1000;
  do {
    if (await check()) return;
    await wait(1000);
  } while (Date.now() < end);
  throw new Error("Tiempo agotado esperando " + label);
}

// Comprueba también el modelo antes de crear volúmenes o conectar las aplicaciones.
function checkSettings(lab, settings) {
  const audit = settings["audit-service"];
  const backend = settings.backend;
  assert.ok(!("JWT_SECRET" in audit) && !("CURSOR_SECRET" in audit), "Auditoría recibió configuración del emisor.");
  assert.equal(audit.AUDIT_DB_URL, "jdbc:postgresql://audit-postgres:5432/audit");
  assert.equal(audit.AUDIT_DB_USER, "audit_writer");
  assert.equal(audit.AUDIT_MIGRATOR_USER, "audit_owner");
  assert.equal(settings["audit-postgres"].POSTGRES_DB, "audit");
  assert.equal(settings.rabbitmq.RABBITMQ_DEFAULT_VHOST, "urbanpulse");
  assert.equal(audit.RABBITMQ_HOST, "rabbitmq");
  assert.equal(audit.BACKEND_BASE_URL, lab.independent ? "http://backend-fixture:8082" : "http://backend:8080");
  assert.ok(audit.AUDIT_SERVICE_KEY && audit.AUDIT_SERVICE_KEY === (backend ?? settings["backend-fixture"]).AUDIT_SERVICE_KEY,
    "No coinciden las credenciales de delegación.");
  if (lab.observability) checkMonitoringSettings(settings, lab.scrapeToken);
  else assert.ok(!audit.URBANPULSE_METRICS_TOKEN && !backend?.URBANPULSE_METRICS_TOKEN);
  if (lab.independent) return;
  assert.ok(backend.JWT_SECRET && backend.CURSOR_SECRET && backend.CURSOR_SECRET !== audit.AUDIT_CURSOR_SECRET,
    "Configuración de firma incompleta.");
  assert.equal(settings.postgres.POSTGRES_DB, "urban-pulse");
  assert.equal(backend.SPRING_DATASOURCE_URL, "jdbc:postgresql://postgres:5432/urban-pulse");
  assert.equal(backend.SPRING_DATASOURCE_USERNAME, "urbanpulse");
  assert.equal(backend.AWS_ENDPOINT_URL_S3, "http://127.0.0.1:9");
  assert.equal(backend.MAIL_HOST, "mailpit");
  assert.equal(backend.MAIL_PORT, "1025");
  assert.equal(backend.AUDIT_PUBLISHER_ENABLED, "true");
  assert.equal(backend.RABBITMQ_HOST, "rabbitmq");
  assert.ok(backend.RABBITMQ_PRODUCER_USER && backend.RABBITMQ_PRODUCER_USER === settings["rabbit-init"].RABBITMQ_PRODUCER_USER,
    "El productor debe coincidir con la cuenta aprovisionada.");
  assert.equal(audit.PORT, "8181");
}

export function checkContainers(lab, containers, seeded = false) {
  assertProject(lab.project);
  const expected = new Set(serviceNames(lab));
  if (seeded) expected.add("db-seed");
  const services = {};
  const settings = {};
  for (const container of containers) {
    const labels = container.Config.Labels;
    assert.equal(labels[projectLabel], lab.project, "Proyecto ajeno.");
    const service = [...expected].find(name => composeService(lab.independent, name) === labels[serviceLabel]);
    assert.ok(expected.delete(service), "Servicio inesperado o ambiguo.");
    const finished = ["db-seed", "rabbit-init"].includes(service);
    const state = container.State;
    if (finished) {
      assert.ok(state.Status === "exited" && state.ExitCode === 0, service + " no terminó correctamente.");
    } else {
      assert.ok(state.Running && !state.Restarting, service + " no está en marcha.");
      assert.deepEqual(Object.keys(container.NetworkSettings.Networks), [lab.project + "_default"]);
      if (service in stores || ["backend", "audit-service"].includes(service)) {
        assert.equal(state.Health?.Status, "healthy", service + " no está sano.");
      }
      const ports = Object.fromEntries(Object.entries(container.NetworkSettings.Ports ?? {}).filter(([, value]) => value));
      const bindings = publications(lab)[service] ?? {};
      assert.equal(Object.keys(ports).length, Object.keys(bindings).length, service + " publica puertos inesperados.");
      for (const [target, pub] of Object.entries(bindings)) {
        assert.deepEqual(ports[target + "/tcp"], [{ HostIp: local, HostPort: String(pub) }], "Puerto ajeno o cambiado.");
      }
      if (monitors.includes(service)) checkMonitoringContainer(service, container, lab.monitorImages[service]);
      if (stores[service]) {
        const [name, path] = stores[service];
        const mounts = container.Mounts.filter(m => m.RW);
        assert.equal(mounts.length, 1, "Almacén ambiguo.");
        const [mount] = mounts;
        assert.ok(mount.Type === "volume" && mount.Name === lab.project + "_" + name && mount.Destination === path,
          "Volumen distinto del reservado para el ensayo.");
      }
    }
    services[service] = container;
    settings[service] = Object.fromEntries(container.Config.Env.map(v => [v.split("=")[0], v.slice(v.indexOf("=") + 1)]));
  }
  assert.equal(expected.size, 0, "Falta un servicio del ensayo.");
  checkSettings(lab, settings);
  return services;
}

export function checkSeed(state) {
  assert.equal(state, "1|10000|9999|10000|1|9", "Carga de desarrollo incompleta.");
}

export function checkImageOwner(image, project, owner, currentId, builtId) {
  // Compose 2.38.2 con Bake no añade la etiqueta del proyecto a la imagen construida.
  assert.ok(owner ? owner === project : Boolean(currentId && currentId === builtId),
    "Imagen distinta de la construida en este ensayo: " + image);
  if (builtId) {
    assert.equal(currentId, builtId, "Imagen distinta de la construida en este ensayo: " + image);
  }
}

async function freePort(port = 0) {
  const server = createServer();
  await new Promise((ok, fail) => server.once("error", fail).listen(port, local, ok));
  const result = server.address().port;
  await new Promise(ok => server.close(ok));
  return result;
}

export function childEnvironment() {
  const system = /^(PATH|PATHEXT|TEMP|TMP|TMPDIR|HOME|USERPROFILE|APPDATA|LOCALAPPDATA|SystemRoot|ComSpec|ProgramFiles|LANG|DOCKER_CONFIG|DOCKER_CONTEXT|XDG_RUNTIME_DIR)$/i;
  return { ...Object.fromEntries(Object.entries(process.env).filter(([name]) => system.test(name))),
    COMPOSE_DISABLE_ENV_FILE: "1", NO_PROXY: "127.0.0.1,localhost", PYTHONDONTWRITEBYTECODE: "1" };
}

/** Crea, verifica y elimina solo recursos del proyecto aleatorio de esta invocación. */
export async function withLab(run, {
  independent = false, envFile = "scripts/env/audit.independent.env", observability = false,
} = {}) {
  assert.ok(!independent || !observability, "El laboratorio independiente usa solo el lector y su doble.");
  const project = prefix + randomBytes(8).toString("hex");
  const env = childEnvironment();
  const docker = (args, options = {}) => (execFileSync("docker", args,
    { env, timeout, encoding: "utf8", maxBuffer: 8 * 1024 * 1024, ...options }) ?? "").trim();
  assert.ok(!process.env.DOCKER_HOST, "Desactiva DOCKER_HOST para usar el motor local.");
  env.DOCKER_CONTEXT = docker(["context", "show"]);
  requireLocal(docker(["context", "inspect", env.DOCKER_CONTEXT, "--format", "{{.Endpoints.docker.Host}}"]));
  assert.equal(docker(["info", "--format", "{{.OSType}}"]), "linux");
  const lab = { project, independent, observability, domainPort: independent ? 8082 : await freePort(),
    auditPort: independent ? 8081 : await freePort() };
  if (observability) {
    lab.prometheusPort = await freePort();
    lab.grafanaPort = await freePort();
    lab.monitorImages = {};
    Object.assign(env, {
      PROMETHEUS_PORT: String(lab.prometheusPort), GRAFANA_PORT: String(lab.grafanaPort),
      URBANPULSE_TARGETS: "lab", URBANPULSE_REMOTE_WRITE: "lab",
      URBANPULSE_METRICS_TOKEN: randomBytes(32).toString("hex"),
    });
  }
  const ports = publications(lab);
  const reserved = Object.values(ports).flatMap(Object.values);
  assert.equal(new Set(reserved).size, reserved.length, "Los puertos del laboratorio deben ser distintos.");
  for (const port of reserved) await freePort(port);
  const file = resolve(independent ? envFile : "scripts/env/audit.integration.env");
  assert.notEqual(basename(file).toLowerCase(), ".env.production", "Usa un entorno de prueba sintético.");
  const inputs = parseEnv(readFileSync(file, "utf8"));

  env.LAB_DOMAIN_PORT = String(lab.domainPort);
  env.LAB_AUDIT_PORT = String(lab.auditPort);
  const stack = ["-f", "compose.yaml", ...(observability ? ["-f", "compose.observability.yaml"] : []),
    "--env-file", "scripts/env/compose.env", "--env-file", "scripts/env/backend.integration.env",
    "--env-file", file, "--profile", independent ? "independent" : "lab"];
  const serviceName = name => composeService(independent, name);
  const compose = (args, options) => docker(["compose", "-p", project, ...stack, ...args], options);
  const config = JSON.parse(compose(["config", "--format", "json"]));
  if (!independent) compose(["--profile", "seed", "config", "--quiet"]);
  assert.equal(config.name, project);
  const logical = serviceNames(lab);
  if (observability) checkMonitoringModel(config, ports);
  assert.deepEqual(Object.keys(config.services).sort(), logical.map(serviceName).sort());
  // El escenario solo recibe las URL y operaciones necesarias. La clave no sale del control de sesión.
  const checks = () => ({ ...lab, scrapeToken: env.URBANPULSE_METRICS_TOKEN });
  checkSettings(checks(), Object.fromEntries(logical.map(key => [key, config.services[serviceName(key)].environment ?? {}])));
  const volumes = Object.keys(stores).filter(key => logical.includes(key)).map(key => {
    const source = config.services[serviceName(key)].volumes.find(mount => mount.type === "volume").source;
    return config.volumes[source].name;
  }).sort();
  assert.deepEqual(volumes, ["audit-data", ...(independent ? [] : ["domain-data"]),
    ...(observability ? ["grafana-data", "prometheus-data"] : []), "rabbit-data"]
    .map(name => project + "_" + name));
  const owned = "label=" + projectLabel + "=" + project;
  const ids = () => docker(["ps", "-aq", "--no-trunc", "--filter", owned]).split(/\s+/).filter(Boolean);
  const inspect = objects => objects.length ? JSON.parse(docker(["inspect", ...objects])) : [];
  const names = type => docker([type, "ls", "--format", "{{.Name}}", "--filter", "name=^" + project + "_"])
    .split(/\s+/).filter(Boolean);
  const images = (independent ? ["audit-service"] : ["backend", "audit-service"]).map(s => project + "-" + serviceName(s));
  assert.ok(!ids().length && !names("volume").length && !names("network").length &&
    images.every(tag => !docker(["image", "ls", "-q", tag])), "Ya existen recursos del proyecto reservado.");
  const verifyOwnership = (complete) => {
    const data = names("volume");
    const networks = names("network");
    if (complete) {
      assert.deepEqual(data.sort(), volumes);
      assert.deepEqual(networks, [project + "_default"]);
    }
    const containers = inspect(ids());
    const allowed = new Set([...logical.map(serviceName), "db-seed"]);
    for (const c of containers) {
      assert.equal(c.Config.Labels[projectLabel], project);
      assert.ok(allowed.delete(c.Config.Labels[serviceLabel]), "Contenedor ambiguo.");
    }
    for (const v of inspect(data)) {
      assert.ok(volumes.includes(v.Name) && v.Labels?.[projectLabel] === project && v.Driver === "local"
        && !Object.keys(v.Options ?? {}).length, "El volumen no pertenece al ensayo.");
    }
    for (const net of inspect(networks)) {
      assert.ok(net.Name === project + "_default" && net.Labels?.[projectLabel] === project &&
        Object.keys(net.Containers ?? {}).every(id => containers.some(c => c.Id === id)), "Red compartida.");
    }
    return containers;
  };
  let services;
  let loaded = false;
  const exec = (service, ...args) => docker(["exec", services[service].Id, ...args]);
  const sql = (query, audit = false) => exec(audit ? "audit-postgres" : "postgres",
    "psql", "-XAtq", "-v", "ON_ERROR_STOP=1", "-U", audit ? "audit_owner" : "urbanpulse",
    "-d", audit ? "audit" : "urban-pulse", "-c", query);
  const migration = "select string_agg(version,',' order by installed_rank) from flyway_schema_history where success";
  const backend = "http://" + local + ":" + lab.domainPort;
  const audit = "http://" + local + ":" + lab.auditPort;
  // Una sonda nueva por destino. Los procesos de carga pueden durar más que el keep-alive del servidor.
  const probe = (url, ms) => fetch(url, { headers: { Connection: "close" }, redirect: "error", signal: AbortSignal.timeout(ms) });
  const ready = async (seeded = loaded) => {
    services = checkContainers(checks(), verifyOwnership(true), loaded || seeded);
    for (const [service, binding] of Object.entries(ports)) {
      for (const [target, pub] of Object.entries(binding)) {
        assert.equal(compose(["port", serviceName(service), target]), local + ":" + pub);
      }
    }
    for (const tag of images) {
      const current = Object.values(services).find(c => tag === project + "-" + c.Config.Labels[serviceLabel]);
      assert.equal(current?.Image, built[tag], "El servicio debe usar la imagen recién construida.");
    }
    if (observability) {
      await until(() => monitoringReady(lab, config.services.grafana.environment), "recogida y paneles de la sesión");
    }
    for (const group of ["liveness", "queries", "ingestion"]) {
      await until(async () => {
        const response = await probe(audit + "/actuator/health/" + group, 6000);
        return response.status === 200 && (await response.json()).status === "UP";
      }, group);
    }
    const connected = (service, isAudit) => {
      const ip = services[service].NetworkSettings.Networks[project + "_default"].IPAddress;
      assert.ok(isIPv4(ip));
      const query = "select exists(select from pg_stat_activity where datname=current_database() " +
        "and client_addr=inet('" + ip + "') and usename='" + (isAudit ? "audit_writer" : "urbanpulse") + "')";
      assert.equal(sql(query, isAudit), "t", "No hay conexión con la base del proyecto.");
    };
    assert.equal(sql(migration, true), versions("audit-service/src/main/resources/db/migration"));
    connected("audit-service", true);
    if (independent) return;
    const user = await probe(backend + "/api/v1/users/me", 5000);
    assert.equal(user.status, 401);
    await user.body.cancel();
    assert.equal(sql(migration), versions("backend/src/main/resources/db/migration"));
    assert.equal(sql("select current_setting('urbanpulse.environment')"), "compose-dev");
    assert.equal(sql("select to_regclass('public.audit_events') is null"), "t");
    connected("backend", false);
    if (seeded) checkSeed(sql(`select (select count(*) from dev_seed_completed),
      (select count(*) from reports),(select count(*) from incidents),
      count(*) filter(where payload::jsonb->>'action'='REPORT_CREATED'),
      count(*) filter(where payload::jsonb->>'action'='REPORT_REASSOCIATED'),
      count(*) filter(where payload::jsonb->>'action'='WORK_ASSIGNED') from audit_outbox`));
  };
  const attached = { ...lab, audit, backend, exec, sql, ready,
    service: (action, name) => {
      assert.ok(["stop", "start", "restart"].includes(action) && services[name]);
      const id = services[name].Id;
      assert.equal(inspect([id])[0].Config.Labels[projectLabel], project);
      docker([action, id], { timeout: 90_000 });
    },
    inspect: name => inspect([services[name].Id])[0],
    logs: name => docker(["logs", "--tail", "300", services[name].Id], { stdio: ["ignore", "pipe", "ignore"] }),
    seed: async () => {
      assert.equal(independent, false);
      await ready();
      compose(["--profile", "seed", "up", "--no-deps", "--exit-code-from", "db-seed", "db-seed"],
        { timeout: 240_000, stdio: "inherit" });
      loaded = true;
      await ready(true);
    },
    dashboardCache: async enabled => {
      assert.ok(!independent && loaded && typeof enabled === "boolean");
      await ready(true);
      env.DASHBOARD_CACHE_ENABLED = String(enabled);
      compose(["up", "--no-build", "--force-recreate", "--no-deps", "-d", "--wait",
        "--wait-timeout", "180", "backend"], { stdio: "inherit", timeout: 240_000 });
      await ready(true);
      assert.ok(services.backend.Config.Env.includes("DASHBOARD_CACHE_ENABLED=" + enabled));
    },
    identities: () => {
      assert.equal(independent, false);
      assert.equal(sql("select count(*) from users"), "0");
      docker(["exec", "-i", services.postgres.Id, "psql", "-Xq", "-v", "identities_only=1", "-U", "urbanpulse",
        "-d", "urban-pulse"], { input: readFileSync("backend/dev/database/seed.sql") });
      assert.equal(sql("select count(*) from users"), "10");
    },
  };
  let built = {};
  let failed = false;
  console.log("Laboratorio local", project, backend, audit);
  const cleanup = independent ? [] : ["--profile", "seed"];
  try {
    compose(["build", ...images.map(tag => tag.slice(project.length + 1))], { stdio: "inherit", timeout: 1_800_000 });
    built = Object.fromEntries(images.map(tag => [tag, docker(["image", "inspect", "-f", "{{.Id}}", tag])]));
    if (!independent) {
      execFileSync(process.execPath, ["tools/integration/check-images.mjs", ...images], { env, stdio: "inherit", timeout });
    }
    if (observability) {
      for (const name of monitors) {
        const image = config.services[name].image;
        const inspectImage = ["image", "inspect", "-f", "{{.Id}}", image];
        try {
          lab.monitorImages[name] = docker(inspectImage, { stdio: ["ignore", "pipe", "ignore"] });
        } catch {
          docker(["pull", image], { stdio: "inherit", timeout: 600_000 });
          lab.monitorImages[name] = docker(inspectImage);
        }
      }
    }
    compose(["up", "--no-build", "-d", "--wait", "--wait-timeout", "240"], { stdio: "inherit", timeout: 600_000 });
    await ready();
    for (const [service, container] of Object.entries(services)) {
      console.log(service, container.Image);
    }
    if (observability) {
      console.log("Grafana", localUrl(lab.grafanaPort), "Prometheus", localUrl(lab.prometheusPort));
    }
    await run(attached, inputs);
  } catch (error) {
    failed = true;
    throw error;
  } finally {
    try {
      verifyOwnership(false);
      compose([...cleanup, "down", "--volumes", "--timeout", "35"], { stdio: "inherit", timeout: 180_000 });
      for (const image of images) {
        if (docker(["image", "ls", "-q", image])) {
          const [{ Id: currentId, Config }] = JSON.parse(docker(["image", "inspect", image]));
          const owner = Config?.Labels?.[projectLabel] ?? "";
          checkImageOwner(image, project, owner, currentId, built[image]);
          docker(["image", "rm", image]);
        }
      }
      assert.ok(!ids().length && !names("volume").length && !names("network").length, "Limpieza incompleta.");
    } catch (cleanupError) {
      if (!failed) throw cleanupError;
      console.error("Error durante la limpieza del laboratorio:", cleanupError);
    }
  }
}
