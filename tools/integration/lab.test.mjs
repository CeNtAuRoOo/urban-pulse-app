import test from "node:test";
import assert from "node:assert/strict";
import { resolve } from "node:path";
import { checkTargets } from "./monitoring.mjs";
import { checkContainers, checkImageOwner, checkSeed, requireLocal, childEnvironment } from "./lab.mjs";

const project = "up-audit-check-1234567890abcdef";
const lab = { project, domainPort: 49152, auditPort: 49153 };
const amqp = ["RABBITMQ_HOST=rabbitmq",
  "AUDIT_SERVICE_KEY=test-only"];
const settings = {
  postgres: ["POSTGRES_DB=urban-pulse"],
  rabbitmq: ["RABBITMQ_DEFAULT_VHOST=urbanpulse"],
  "audit-postgres": ["POSTGRES_DB=audit"],
  backend: [...amqp, "RABBITMQ_PRODUCER_USER=audit_producer", "JWT_SECRET=test", "CURSOR_SECRET=domain", "AUDIT_PUBLISHER_ENABLED=true",
    "SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/urban-pulse",
    "SPRING_DATASOURCE_USERNAME=urbanpulse", "AWS_ENDPOINT_URL_S3=http://127.0.0.1:9",
    "MAIL_HOST=mailpit", "MAIL_PORT=1025"],
  "audit-service": [...amqp, "PORT=8181", "AUDIT_CURSOR_SECRET=audit", "AUDIT_DB_USER=audit_writer",
    "AUDIT_MIGRATOR_USER=audit_owner", "AUDIT_DB_URL=jdbc:postgresql://audit-postgres:5432/audit",
    "BACKEND_BASE_URL=http://backend:8080"],
  "rabbit-init": ["RABBITMQ_PRODUCER_USER=audit_producer"], mailpit: [], "db-seed": [],
};
function fixture() {
  const names = { postgres: "domain-data", "audit-postgres": "audit-data", rabbitmq: "rabbit-data" };
  return Object.fromEntries(Object.entries(settings).map(([name, env]) => {
    const port = name === "backend" ? 8080 : name === "audit-service" ? 8181 : null;
    const pub = port === 8080 ? lab.domainPort : lab.auditPort;
    const service = ["backend", "postgres", "db-seed"].includes(name) ? name : name + "-lab";
    return [name, {
      Config: { Labels: { "com.docker.compose.project": project, "com.docker.compose.service": service }, Env: [...env] },
      NetworkSettings: { Networks: { [project + "_default"]: {} },
        Ports: port ? { [port + "/tcp"]: [{ HostIp: "127.0.0.1", HostPort: String(pub) }] } : {} },
      State: ["db-seed", "rabbit-init"].includes(name) ? { Status: "exited", ExitCode: 0 }
        : { Running: true, Health: { Status: "healthy" } },
      Mounts: names[name] ? [{ Name: project + "_" + names[name], Type: "volume", RW: true,
        Destination: name === "rabbitmq" ? "/var/lib/rabbitmq" : "/var/lib/postgresql" }] : [],
    }];
  }));
}

test("el ensayo solo admite sockets locales, proyecto exclusivo y carga completa", () => {
  requireLocal("npipe:////./pipe/dockerDesktopLinuxEngine");
  requireLocal("unix:///var/run/docker.sock");
  assert.throws(() => requireLocal("tcp://host:2376"));
  assert.throws(() => requireLocal("unix:///var/run/docker.sock", "ssh://host"));
  assert.throws(() => checkContainers({ ...lab, project: "urban-pulse-app" }, []));
  assert.doesNotThrow(() => checkContainers(lab, Object.values(fixture()), true));
  checkSeed("1|10000|9999|10000|1|9");
  for (const invalid of ["", "0|10000|9999|10000|1|9", "1|10000|9999|10000|1|8", "1|0|0|0|0|0"]) {
    assert.throws(() => checkSeed(invalid));
  }
  assert.ok(!Object.keys(childEnvironment()).some(key => /^(AWS|BACKEND|RABBITMQ|K6|JWT|SPRING|AUDIT)_/.test(key)));
});

test("ni k6 ni Compose heredan destinos remotos, credenciales o perfiles de monitorización", () => {
  const keys = ["K6_OUT", "K6_PROMETHEUS_RW_SERVER_URL", "K6_PROMETHEUS_RW_BEARER_TOKEN", "K6_TAGS",
    "K6_CLOUD_TOKEN", "GRAFANA_USER", "GRAFANA_PASSWORD", "PROMETHEUS_PORT", "GRAFANA_PORT",
    "URBANPULSE_METRICS_TOKEN", "URBANPULSE_LOG_LEVEL", "URBANPULSE_TARGETS", "URBANPULSE_PANELS",
    "URBANPULSE_REMOTE_WRITE", "COMPOSE_PROFILES", "COMPOSE_FILE", "HTTP_PROXY", "HTTPS_PROXY"];
  const previous = { ...process.env };
  try {
    for (const key of keys) process.env[key] = "external-test-value";
    const env = childEnvironment();
    for (const key of keys) assert.ok(!(key in env), key);
    assert.equal(env.NO_PROXY, "127.0.0.1,localhost");
    assert.equal(env.COMPOSE_DISABLE_ENV_FILE, "1");
  } finally {
    for (const key of keys) {
      if (key in previous) process.env[key] = previous[key];
      else delete process.env[key];
    }
  }
});

for (const [label, change] of Object.entries({
  "volumen habitual": c => c.postgres.Mounts[0].Name = "urban-pulse-dev_domain-data",
  "montaje de auditoría ajeno": c => c["audit-postgres"].Mounts[0].Type = "bind",
  "almacén compartido": c => c.rabbitmq.Mounts = c.postgres.Mounts,
  "otro proyecto": c => c.backend.Config.Labels["com.docker.compose.project"] = "alien",
  "doble dominio": c => c.other = c.backend,
  "otro puerto de dominio": c => c.backend.NetworkSettings.Ports["8080/tcp"][0].HostPort = "8080",
  "otro puerto de auditoría": c => c["audit-service"].NetworkSettings.Ports["8181/tcp"][0].HostPort = "8081",
  "red compartida": c => c.backend.NetworkSettings.Networks.shared = {},
  "base distinta": c => c.backend.Config.Env.push("SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/work"),
  "lector no emparejado": c => c["audit-service"].Config.Env.push("BACKEND_BASE_URL=http://other:8080"),
  "SMTP fuera de Mailpit": c => c.backend.Config.Env.push("MAIL_HOST=fuera.invalid"),
  "S3 externo": c => c.backend.Config.Env.push("AWS_ENDPOINT_URL_S3=https://fuera.invalid"),
  "productor distinto del aprovisionado": c => c.backend.Config.Env.push("RABBITMQ_PRODUCER_USER=other"),
  "publicador deshabilitado": c => c.backend.Config.Env.push("AUDIT_PUBLISHER_ENABLED=false"),
  "emisor local": c => c["audit-service"].Config.Env.push("JWT_SECRET=invalid"),
  "broker sin salud": c => c.rabbitmq.State.Health.Status = "unhealthy",
  "carga fallida": c => c["db-seed"].State.ExitCode = 1,
  "carga ausente": c => delete c["db-seed"],
})) {
  test("bloquea " + label + " antes de enviar peticiones", () => {
    const containers = fixture();
    change(containers);
    let requests = 0;
    assert.throws(() => {
      checkContainers(lab, Object.values(containers), true);
      requests++;
    });
    assert.equal(requests, 0);
  });
}

test("acepta la imagen construida con o sin etiqueta de proyecto", () => {
  const image = project + "-audit-service";
  assert.doesNotThrow(() => checkImageOwner(image, project, project, "sha256:abc", "sha256:abc"));
  assert.doesNotThrow(() => checkImageOwner(image, project, project, "sha256:abc", undefined));
  assert.doesNotThrow(() => checkImageOwner(image, project, "", "sha256:abc", "sha256:abc"));
});

for (const [label, owner, currentId, builtId] of [
  ["etiqueta de otro proyecto", "alien", "sha256:abc", "sha256:abc"],
  ["imagen distinta sin etiqueta", "", "sha256:def", "sha256:abc"],
  ["imagen sin etiqueta ni registro de build", "", "sha256:abc", undefined],
  ["identificadores vacíos sin etiqueta", "", "", ""],
  ["imagen reemplazada con la misma etiqueta", project, "sha256:def", "sha256:abc"],
]) {
  test("bloquea la eliminación: " + label, () => {
    const image = project + "-audit-service";
    assert.throws(() => checkImageOwner(image, project, owner, currentId, builtId));
  });
}

test("la sesión exige sus dos targets exactos, con el puerto interno de auditoría", () => {
  const targets = ["backend", "audit-service"].map(service => {
    const instance = service === "backend" ? "backend:8080" : "audit-service-lab:8181";
    return { labels: { job: "urbanpulse", service, instance }, health: "up",
      scrapeUrl: "http://" + instance + "/actuator/prometheus" };
  });
  assert.equal(checkTargets(targets), true);
  assert.equal(checkTargets([]), false);
  assert.throws(() => checkTargets([...targets, targets[0]]));
  targets[1].health = "down";
  assert.equal(checkTargets(targets), false);
  targets[1].scrapeUrl = "http://audit-service:8081/actuator/prometheus";
  assert.throws(() => checkTargets(targets));
});

test("el laboratorio monitorizado exige puertos, credencial, imágenes y volúmenes propios", () => {
  const monitored = { ...lab, observability: true, scrapeToken: "a".repeat(64), prometheusPort: 49154, grafanaPort: 49155,
    monitorImages: { prometheus: "image-p", grafana: "image-g" } };
  const make = () => {
    const containers = fixture();
    const key = "URBANPULSE_METRICS_TOKEN=" + "a".repeat(64);
    for (const service of ["backend", "audit-service"]) containers[service].Config.Env.push(key);
    for (const service of ["prometheus", "grafana"]) {
      const collector = service === "prometheus";
      const container = containers[service] = structuredClone(containers.backend);
      container.Image = monitored.monitorImages[service];
      container.HostConfig = { Privileged: false };
      container.Config.Env = collector ? [key, "REMOTE_WRITE=lab"]
        : ["URBANPULSE_TARGETS=lab", "GF_AUTH_ANONYMOUS_ENABLED=false"];
      container.Config.Labels["com.docker.compose.service"] = service;
      container.NetworkSettings.Ports = { [collector ? "9090/tcp" : "3000/tcp"]:
        [{ HostIp: "127.0.0.1", HostPort: String(monitored[service + "Port"]) }] };
      const paths = collector ? ["/etc/prometheus/prometheus.yml", "/etc/prometheus/targets.json"]
        : ["/etc/grafana/provisioning/datasources", "/etc/grafana/provisioning/dashboards/urbanpulse.yaml",
          "/etc/urbanpulse"];
      container.Mounts = [{ Type: "volume", Name: project + "_" + service + "-data",
        Destination: collector ? "/prometheus" : "/var/lib/grafana", RW: true },
      ...paths.map(Destination => ({ Destination, Type: "bind", RW: false, Source: resolve("observability",
        Destination.replace("/etc/prometheus/targets.json", "prometheus/lab.json")
          .replace("/etc/urbanpulse", "grafana/dashboards").replace("/etc/", "")) }))];
    }
    return containers;
  };
  assert.doesNotThrow(() => checkContainers(monitored, Object.values(make()), true));
  assert.throws(() => checkContainers(lab, Object.values(make()), true));
  for (const mutate of [
    c => c.prometheus.Image = "foreign",
    c => c.prometheus.Mounts[1].Source = resolve("other"),
    c => ["backend", "audit-service", "prometheus"].forEach(name => {
      c[name].Config.Env.push("URBANPULSE_METRICS_TOKEN=" + "b".repeat(64));
    }),
    c => c.prometheus.Mounts[0].Name = "other",
    c => c.grafana.Mounts[1].RW = true,
    c => c.grafana.HostConfig.Privileged = true,
    c => c.prometheus.NetworkSettings.Ports["9090/tcp"][0].HostIp = "0.0.0.0",
    c => c.prometheus.Config.Env.push("REMOTE_WRITE=off"),
    c => c.backend.Config.Env.push("URBANPULSE_METRICS_TOKEN="),
    c => c.grafana.Config.Env.push("GF_AUTH_ANONYMOUS_ENABLED=true"),
  ]) {
    const state = make();
    mutate(state);
    assert.throws(() => checkContainers(monitored, Object.values(state), true));
  }
});
