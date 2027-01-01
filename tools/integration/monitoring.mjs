// Solo en el proyecto efímero. Ningún destino o credencial procede del CLI de k6 ni de su entorno.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

const sources = {
  prometheus: {
    "/etc/prometheus/prometheus.yml": "prometheus/prometheus.yml",
    "/etc/prometheus/targets.json": "prometheus/lab.json",
  },
  grafana: {
    "/etc/grafana/provisioning/datasources": "grafana/provisioning/datasources",
    "/etc/grafana/provisioning/dashboards/urbanpulse.yaml": "grafana/provisioning/dashboards/urbanpulse.yaml",
    "/etc/urbanpulse": "grafana/dashboards",
  },
};
const targets = { backend: "backend:8080", "audit-service": "audit-service-lab:8181" };
export const monitors = Object.keys(sources);

export function localUrl(port) {
  assert.ok(Number.isInteger(port) && port > 0 && port <= 65535, "Puerto de consulta inválido.");
  return "http://127.0.0.1:" + port;
}

export function checkMonitoringModel(config, ports) {
  for (const name of monitors) {
    const service = config.services[name];
    const repo = name === "prometheus" ? "prom/prometheus" : "grafana/grafana";
    assert.ok(service.image?.startsWith(repo + ":") && /:[\w.]+@sha256:[a-f0-9]{64}$/.test(service.image)
      && !service.build, "Se requiere una imagen oficial fijada por digest.");
    assert.ok(!service.privileged && !service.cap_add && !service.extra_hosts && !service.devices
      && !service.network_mode && !service.pid && !service.volumes_from, "Privilegios o redes inesperados.");
    assert.deepEqual(Object.keys(service.networks), ["default"]);
    assert.equal(service.ports.length, 1);
    const [port] = service.ports;
    assert.ok(port.host_ip === "127.0.0.1" && port.protocol === "tcp"
      && ports[name][port.target] === Number(port.published), "Publicación operativa ajena.");
    const mounts = service.volumes.filter(m => m.type !== "volume");
    assert.equal(mounts.length, Object.keys(sources[name]).length);
    assert.equal(service.volumes.length, mounts.length + 1);
    const volume = service.volumes.find(m => m.type === "volume");
    const path = name === "prometheus" ? "/prometheus" : "/var/lib/grafana";
    const store = config.volumes[volume.source];
    assert.ok(volume.target === path && !volume.read_only && volume.source === name + "-data"
      && store.name === config.name + "_" + volume.source && !store.external
      && (!store.driver || store.driver === "local") && !store.driver_opts, "Volumen operativo ajeno.");
    for (const [target, file] of Object.entries(sources[name])) {
      assert.ok(mounts.some(m => m.type === "bind" && m.read_only && m.target === target
        && resolve(m.source) === resolve("observability", file)), "Montaje ajeno a la configuración local.");
    }
  }
  assert.deepEqual(JSON.parse(readFileSync("observability/prometheus/lab.json", "utf8")),
    Object.entries(targets).map(([service, address]) => ({
      targets: [address], labels: { service, __metrics_path__: "/actuator/prometheus" },
    })));
}

export function checkMonitoringContainer(name, container, expectedImage) {
  assert.ok(expectedImage && container.Image === expectedImage, "Imagen auxiliar reemplazada.");
  assert.ok(!container.HostConfig.Privileged && !container.HostConfig.CapAdd?.length);
  const readonly = container.Mounts.filter(m => !m.RW);
  assert.deepEqual(readonly.map(m => m.Destination).sort(), Object.keys(sources[name]).sort());
  assert.ok(readonly.every(m => m.Type === "bind" && m.Source
    && resolve(m.Source) === resolve("observability", sources[name][m.Destination])),
  "Se esperaba la configuración local de solo lectura.");
}

export function checkMonitoringSettings(settings, expectedToken) {
  const { backend, prometheus, grafana } = settings;
  const token = prometheus.URBANPULSE_METRICS_TOKEN;
  assert.ok(/^[a-f0-9]{64}$/.test(token) && token === expectedToken
    && token === backend.URBANPULSE_METRICS_TOKEN
    && token === settings["audit-service"].URBANPULSE_METRICS_TOKEN && !grafana.URBANPULSE_METRICS_TOKEN
    && ![backend.JWT_SECRET, backend.CURSOR_SECRET, backend.AUDIT_SERVICE_KEY].includes(token),
  "La recogida necesita una credencial propia del laboratorio.");
  assert.ok(prometheus.REMOTE_WRITE === "lab" && grafana.URBANPULSE_TARGETS === "lab"
    && grafana.GF_AUTH_ANONYMOUS_ENABLED === "false", "Perfil de observabilidad incorrecto.");
}

async function api(port, path, headers) {
  const response = await fetch(localUrl(port) + path, { redirect: "error", signal: AbortSignal.timeout(6000),
    headers: { ...headers, Connection: "close" } });
  assert.equal(response.status, 200, "El destino operativo no responde correctamente.");
  return response.json();
}

export async function query(port, expression, time) {
  const params = new URLSearchParams({ query: expression });
  if (time !== undefined) {
    assert.ok(Number.isFinite(time));
    params.set("time", String(time));
  }
  const answer = await api(port, "/api/v1/query?" + params);
  assert.equal(answer.status, "success");
  return answer.data.result;
}

export function checkTargets(active) {
  if (active.length < 2) return false;
  assert.equal(active.length, 2, "Sobran objetivos de scraping.");
  for (const [service, address] of Object.entries(targets)) {
    const item = active.find(t => t.labels.service === service);
    assert.ok(item?.labels.job === "urbanpulse" && item.labels.instance === address
      && item.scrapeUrl === "http://" + address + "/actuator/prometheus", "El destino no es el del laboratorio.");
    if (item.health !== "up") return false;
  }
  return true;
}

export async function monitoringReady(lab, grafana) {
  const { prometheusPort, grafanaPort } = lab;
  const flags = await api(prometheusPort, "/api/v1/status/flags");
  assert.equal(flags.data["web.enable-remote-write-receiver"], "true");
  const targets = await api(prometheusPort, "/api/v1/targets?state=active");
  if (!checkTargets(targets.data.activeTargets)) return false;
  const user = grafana.GF_SECURITY_ADMIN_USER + ":" + grafana.GF_SECURITY_ADMIN_PASSWORD;
  const headers = { Authorization: "Basic " + Buffer.from(user).toString("base64") };
  const source = await api(grafanaPort, "/api/datasources/uid/urbanpulse", headers);
  assert.equal(source.url, "http://prometheus:9090");
  const panels = await api(grafanaPort, "/api/search?type=dash-db", headers);
  return ["up-overview", "up-java", "up-audit", "up-events", "up-dashboard", "up-k6"].every(uid => panels.some(p => p.uid === uid));
}
