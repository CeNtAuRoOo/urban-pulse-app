import test from "node:test";
import assert from "node:assert/strict";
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
