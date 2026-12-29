// Comprueba el mapa, el foco, la navegación y el cambio de cuenta contra las API del laboratorio.
const assert = require("node:assert/strict");
const { suite } = require("./browser-tools.cjs");
const { web } = require("./test-lab.cjs");

async function mapData(c, act) {
  const res = await c.expectResponse("/map/incidents", "GET", 200, act);
  const query = new URL(res.url()).searchParams;
  const zoom = Number(query.get("zoom"));
  assert.ok(Number.isInteger(zoom) && zoom >= 0 && zoom <= 22);
  for (const axis of ["Lat", "Lon"]) {
    const span = Number(query.get("max" + axis)) - Number(query.get("min" + axis));
    assert.ok(span > 0 && span <= 1440 / 2 ** zoom);
  }
  const body = await res.json();
  assert.equal(body.count, body.items.length);
  assert.equal(
    body.totalIncidents,
    body.items.reduce((sum, item) => sum + (item.type === "CLUSTER" ? item.incidentCount : 1), 0)
  );
  await c.see(new RegExp("Zoom de consulta " + zoom + "$"));
  const markers = c.page.frameLocator("iframe").locator(".up-count,.up-point");
  if (body.count) await markers.nth(body.count - 1).waitFor({ state: "attached" });
  return { query, body, markers };
}

async function drill(c, view, staff) {
  for (let i = 0; i < 7; i++) {
    const { body, markers } = view;
    const index = body.items.findIndex(
      (item) => item.type === "INCIDENT" && item.canAccessPrivateDetail === staff
    );
    if (index >= 0) {
      const item = body.items[index],
        element = markers.nth(index);
      assert.equal(await element.getAttribute("aria-label"), item.title);
      await element.focus();
      await c.page.keyboard.press("Enter");
      await c.see(item.title);
      if (staff) {
        assert.equal(item.coordinatePrecision, "EXACT");
        await c.link("Abrir incidencia").waitFor();
        const response = await c.expectResponse("/incidents/" + item.incidentId, "GET", 200, () =>
          c.link("Abrir incidencia").click()
        );
        assert.equal((await response.json()).incidentId, item.incidentId);
        await c.link("Mapa de incidencias").last().waitFor();
      } else {
        assert.equal(await c.link("Abrir incidencia").count(), 0);
        await c.see(/La consulta en el mapa no concede acceso/);
        const selection = c.page.getByRole("dialog");
        await selection.waitFor();
        assert.equal(await selection.getByRole("button", { name: /Cerrar/ }).count(), 1);
        await c.accessibility("punto");
        await c.page.keyboard.press("Escape");
        await selection.waitFor({ state: "detached" });
        assert.equal(await c.page.locator("iframe").evaluate((frame) => frame.tabIndex), 0);
      }
      return;
    }
    const group = body.items.findIndex((item) => item.type === "CLUSTER");
    assert.ok(group >= 0, "No se ha encontrado ninguna agrupación ni incidencia.");
    await markers.nth(group).focus();
    view = await mapData(c, () => c.page.keyboard.press("Enter"));
  }
  throw new Error("No se pudo llegar a los marcadores individuales.");
}

suite(async (open) => {
  const c = await open(360, 800);
  const { page, ctx } = c;
  await ctx.grantPermissions([], { origin: web });
  await c.login("citizen", "/reports/new");
  await c.click("Usar mi ubicación");
  await c.see(/No hemos podido obtener tu ubicación/);
  const map = page.frameLocator("iframe").locator("#map");
  await map.click({ position: { x: 149, y: 145 } });
  await page.frameLocator("iframe").locator(".up-pin").waitFor();
  assert.ok(await c.field("Latitud").inputValue());
  assert.ok(await c.field("Longitud").inputValue());
  await c.accessibility();
  await c.link("Mapa").click();
  await c.button("Seguir editando").waitFor();
  await c.accessibility();
  await page.keyboard.press("Escape");
  await c.button("Seguir editando").waitFor({ state: "detached" });
  await page.waitForFunction(() => document.activeElement?.textContent?.includes("Mapa"));
  await c.link("Mapa").click();
  const view = await mapData(c, () => c.click("Descartar cambios"));
  await c.accessibility("agrupaciones");
  await drill(c, view, false);
  console.log("OK · geolocalización denegada, punto manual, cambios no guardados y mapa ciudadano");

  await c.button("Menú").focus();
  await page.keyboard.press("Enter");
  await c.button("Cerrar ventana").waitFor();
  assert.equal(await page.getByRole("dialog", { name: "Menú" }).count(), 1);
  await c.accessibility("menú");
  await page.keyboard.press("Tab");
  assert.ok(await page.evaluate(() => !!document.activeElement.closest('[role="dialog"]')));
  await page.keyboard.press("Escape");
  await page.waitForFunction(() => document.activeElement?.textContent?.includes("Menú"));
  const assets = "/urban-assets";
  const catalog = await c.expectResponse(assets, "GET", 200, () => c.link("Activos").click(), "8083");
  const { data, pagination } = await catalog.json();
  assert.equal(data.length, 20);
  assert.ok(pagination.nextCursor);
  await c.expectResponse(assets, "GET", 200, () => c.click("Siguiente"), "8083", {
    cursor: pagination.nextCursor,
  });
  await c.see("Página 2");
  await c.click("Anterior");
  const first = data[0];
  assert.equal(first.name, "Fuente de prueba 00");
  const detail = await c.expectResponse(
    assets + "/" + first.id,
    "GET",
    200,
    () => c.button(/Fuente de prueba 00/).click(),
    "8083"
  );
  assert.deepEqual(await detail.json(), first);
  await c.see(first.geom);
  await c.click("Cerrar ventana");
  await c.fill("Origen (opcional)", "sin-datos");
  await c.click("Filtrar catálogo");
  await c.see("No hay activos en esta consulta");
  await c.fill("Origen (opcional)", "demo");
  await c.click("Filtrar catálogo");
  await c.see(first.name);
  await c.accessibility("Catálogo de contexto");

  await c.click("Modo · Por proximidad");
  await ctx.setGeolocation({ latitude: 36.7213, longitude: -4.4214, accuracy: 3 });
  await ctx.grantPermissions(["geolocation"], { origin: web });
  await c.click("Usar mi ubicación");
  await page.waitForFunction(() => document.querySelector('[aria-label="Latitud"]').value === "36.7213");
  const res = await c.expectResponse(assets, "GET", 200, () => c.click("Buscar cerca"), "8083", {
    radiusMeters: "500",
  });
  const query = new URL(res.url()).searchParams;
  assert.equal(query.has("accuracyMeters"), false);
  assert.equal(query.has("pageSize"), false);
  assert.equal(query.get("radiusMeters"), "500");
  await c.see(/Orden de proximidad/);
  await c.accessibility();
  console.log("OK · menú, foco, teclado y proximidad con ubicación simulada y API de contexto real");

  await c.click("Menú");
  await c.click("Cerrar sesión");
  await c.field("Correo electrónico").waitFor();
  assert.equal(await page.evaluate(() => sessionStorage.getItem("urbanpulse.session.v1") === null), true);
  await page.setViewportSize({ width: 1440, height: 950 });
  await c.prepareLogin("admin", "/map");
  const all = await mapData(c, c.submitLogin);
  assert.equal(all.query.has("status"), false);
  assert.equal(all.query.has("categoryId"), false);
  await c.accessibility("vista municipal");
  const filtered = await mapData(c, () => c.select("Estado", "CLOSED"));
  assert.equal(filtered.query.get("status"), "CLOSED");
  // El recorrido de dominio cierra un expediente antes de ejecutar esta comprobación.
  await drill(c, filtered, true);
  await c.button("Incidencia · Comentarios").waitFor();
  await c.accessibility();
  await c.click("Cerrar sesión");
  await c.field("Correo electrónico").waitFor();
  await c.login("citizen", "/users");
  await c.see("Acceso restringido");
  assert.equal(await c.link("Usuarios").count(), 0);
  await c.accessibility();
  await c.close();
  console.log("OK · cambio de cuenta, vista privada del mapa, filtro por estado y denegación de ruta");
});
