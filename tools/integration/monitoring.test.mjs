// Configuración declarativa. Estas comprobaciones no levantan el laboratorio ni necesitan Docker.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";

const root = new URL("../../observability/", import.meta.url);
const json = path => JSON.parse(readFileSync(new URL(path, root), "utf8"));

test("los procesos seleccionados para scraping corresponden al perfil y al puerto interno", () => {
  const environments = {
    stack: {
      backend: "backend:8080/actuator/prometheus",
      "audit-service": "audit-service:8081/actuator/prometheus",
      "urban-context-service": "urban-context-service:8083/metrics",
      "context-ingest": "context-ingest:9091/metrics",
    },
    audit: { "audit-service": "audit-service-fixture:8081/actuator/prometheus" },
    lab: {
      backend: "backend:8080/actuator/prometheus",
      "audit-service": "audit-service-lab:8181/actuator/prometheus",
    },
  };
  for (const [mode, expected] of Object.entries(environments)) {
    const groups = json("prometheus/" + mode + ".json");
    assert.equal(groups.length, Object.keys(expected).length);
    const entries = groups.map(({ labels, targets }) => {
      assert.equal(targets.length, 1);
      return [labels.service, targets[0] + (labels.__metrics_path__ ?? "/metrics")];
    });
    assert.deepEqual(Object.fromEntries(entries), expected);
  }
});

test("Grafana usa la fuente local, consultas con filtros definidos e identificadores únicos por vista", () => {
  const dashboards = [];
  const path = "grafana/dashboards/";
  for (const file of readdirSync(new URL(path, root), { recursive: true })) {
    if (!file.endsWith(".json")) continue;
    const dashboard = json(path + file.replaceAll("\\", "/"));
    dashboards.push(dashboard.uid);
    const variables = dashboard.templating.list.map(item => item.name);
    const ids = new Set();
    assert.ok(dashboard.panels.length);
    for (const panel of dashboard.panels) {
      assert.ok(panel.title && panel.description && panel.fieldConfig.defaults.unit);
      assert.deepEqual(panel.datasource, { type: "prometheus", uid: "urbanpulse" });
      assert.ok(!ids.has(panel.id));
      ids.add(panel.id);
      assert.ok(panel.targets.length);
      for (const target of panel.targets) {
        assert.ok(target.legendFormat && target.expr);
        for (const [, name] of target.expr.matchAll(/\$(\w+)/g)) {
          assert.ok([...variables, "__rate_interval", "__interval"].includes(name), name);
        }
        if (dashboard.uid === "up-k6" && !target.expr.includes("k6_vus")) {
          assert.match(target.expr, /traffic="nominal"/);
          assert.match(target.expr, /run=~"\$run"/);
        }
      }
    }
  }
  assert.deepEqual(dashboards.sort(), ["up-audit", "up-context", "up-dashboard", "up-events", "up-java", "up-k6", "up-overview"]);
});
