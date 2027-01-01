// El panel se contrasta con las tres lecturas del dominio en el laboratorio con seed.
const assert = require("node:assert/strict");
const { suite } = require("./browser-tools.cjs");

const stats = "/analytics/statistics";
const rows = "/analytics/incidents";
const map = "/map/incidents";

async function readings(app, act, filters = {}) {
  const wait = (path, params) => app.expectResponse(path, "GET", 200, async () => {}, "8080", params);
  const [summary, page, features] = await Promise.all([
    wait(stats, filters),
    wait(rows, filters),
    wait(map, { ...filters, scope: "operational" }),
    act(),
  ]);
  const [totals, list, area] = await Promise.all([summary.json(), page.json(), features.json()]);
  assert.equal(totals.total, list.pagination.totalItems);
  assert.ok(area.totalIncidents <= totals.total);
  await app.see(totals.total.toLocaleString("es-ES"));
  await app.see(/en la zona ·/);
  if (!totals.total) await app.see("Sin expedientes");
  return { totals, list, area };
}

suite(async (open) => {
  const app = await open();
  const { page } = app;
  const calls = [];
  page.on("request", (req) => {
    const path = new URL(req.url()).pathname.slice(7);
    if (req.method() === "GET" && [stats, rows, map].includes(path)) calls.push(path);
  });
  await app.prepareLogin("operator", "/");
  const global = await readings(app, app.submitLogin);
  assert.equal(new URL(page.url()).pathname, "/dashboard");
  assert.ok(global.totals.total > 9000);
  await app.accessibility("Panel municipal");
  assert.equal(calls.filter((path) => path === stats).length, 1);
  assert.equal(calls.filter((path) => path === rows).length, 1);
  const markers = page.frameLocator("iframe").locator(".up-count");
  await markers.first().focus();
  const zoom = await app.expectResponse(map, "GET", 200, () => page.keyboard.press("Enter"));
  assert.equal(new URL(zoom.url()).searchParams.get("scope"), "operational");
  assert.equal(calls.filter((path) => path !== map).length, 2);
  await app.click("Ver cifras diarias");
  await app.click("Ocultar días");
  for (const [dimension, missing] of [
    ["Categoría", "Sin categoría"],
    ["Prioridad", "Sin clasificar"],
    ["Departamento", "Sin departamento"],
  ]) {
    await app.click("Agrupar por · " + dimension);
    await app.see(missing);
  }
  await app.click("Agrupar por · Estado");
  const next = await app.expectResponse(rows, "GET", 200, () => app.click("Siguiente"), "8080", {
    page: "2",
  });
  assert.equal((await next.json()).pagination.page, 2);
  const sorted = await app.expectResponse(rows, "GET", 200, () => app.select("Orden", "priority,desc"));
  assert.equal((await sorted.json()).pagination.page, 1);
  const item = (await sorted.json()).data.find((row) => row.category && row.priority);
  assert.ok(item);
  await app.button("Filtros").press("Enter");
  await app.select("Estado", item.status);
  await app.select("Categoría", item.category.id);
  await app.select("Prioridad", item.priority);
  const selection = { status: item.status, priority: item.priority, categoryId: item.category.id };
  if (item.assignedDepartment) {
    await app.select("Departamento", item.assignedDepartment.id);
    selection.departmentId = item.assignedDepartment.id;
  }
  await app.fill("Alta desde", "2026-01-01");
  await app.fill("Alta hasta", "2026-04-01");
  const countBefore = calls.length;
  await app.click("Aplicar filtros");
  await app.see(/Selecciona como máximo 90 días/);
  assert.equal(calls.length, countBefore);
  const madrid = new Intl.DateTimeFormat("sv-SE", { timeZone: "Europe/Madrid" });
  selection.from = selection.to = madrid.format(new Date(item.createdAt));
  await app.fill("Alta desde", selection.from);
  await app.fill("Alta hasta", selection.to);
  const filtered = await readings(app, () => app.click("Aplicar filtros"), selection);
  assert.deepEqual(filtered.totals.createdDaily, [{ date: selection.from, count: filtered.totals.total }]);
  await app.see(/Altas del .*\(Madrid\)/);
  assert.ok(filtered.totals.total > 0 && filtered.totals.total < global.totals.total);
  await readings(app, () => app.click("Actualizar"), selection);
  const { incidentId } = filtered.list.data[0];
  const row = page.locator('a[href^="/incidents/' + incidentId + '?"]').first();
  await app.expectResponse("/incidents/" + incidentId, "GET", 200, () => row.click());
  await app.link("Panel municipal").last().click();
  await app.button(/Filtros \(/).waitFor();
  await app.see(/en la zona ·/);
  await readings(app, () => app.click("Limpiar"));
  await app.click("Cerrar sesión");
  await app.field("Correo electrónico").waitFor();
  calls.length = 0;
  await page.evaluate(() => {
    window.panelExposed = false;
    const watch = new MutationObserver(() => {
      if (document.body.textContent.includes("Indicadores calculados")) window.panelExposed = true;
    });
    watch.observe(document.body, { childList: true, subtree: true, characterData: true });
  });
  await app.fill("Correo electrónico", "demo.citizen@urbanpulse.test");
  await app.fill("Contraseña", require("./test-lab.cjs").secret);
  await app.submitLogin();
  await app
    .link(/Mi perfil/)
    .first()
    .waitFor();
  assert.equal(await app.text(/Indicadores calculados/).count(), 0);
  assert.equal(await page.evaluate(() => window.panelExposed), false);
  assert.equal(calls.length, 0);
  await app.visit("/dashboard");
  await app.see("Acceso restringido");
  assert.equal(calls.length, 0);
  await app.close();
  console.log("OK · panel, zoom, filtros, paginación, detalle y cambio de cuenta");

  for (const [name, width] of [
    ["technician", 360],
    ["coordinator", 768],
    ["admin", 390],
  ]) {
    const c = await open(width, 844);
    await c.prepareLogin(name, "/");
    const { totals } = await readings(c, c.submitLogin);
    if (name === "admin") assert.equal(totals.total, global.totals.total);
    else assert.ok(totals.total < global.totals.total);
    await c.accessibility("Panel de " + name);
    await c.click("Filtros");
    await c.field("Categoría").waitFor();
    await c.layout();
    await c.close();
  }
  const audit = await open();
  await audit.login("auditor", "/");
  await audit.page.waitForURL("**/audit");
  await audit.visit("/dashboard");
  await audit.see("Acceso restringido");
  await audit.close();
  console.log("OK · inicio por perfil, acceso directo y tamaños de 360, 390, 768 y 1440 px");
});
