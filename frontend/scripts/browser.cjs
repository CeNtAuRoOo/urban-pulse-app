// Recorridos de dominio sin interceptar las respuestas. Todos los recursos modificados se crean en esta ejecución.
const assert = require("node:assert/strict");
const { suite } = require("./browser-tools.cjs");
const department = "019a0000-0000-7000-8000-000000000201";
const technician = "019a0000-0000-7000-8000-000000000004";
const category = "019a0000-0000-7000-8000-000000000103";

async function create(c, title) {
  await c.visit("/reports/new");
  await c.fill("Título", title);
  await c.fill("Descripción", "Hay baldosas levantadas junto a la marquesina de la parada.");
  await c.fill("Latitud", "36,7213");
  await c.fill("Longitud", "-4,4214");
  await c.click("Centrar en el punto");
  const result = await c.expectResponse("/reports", "POST", 201, () => c.click("Enviar reporte"));
  await c.see(title);
  return result.json();
}

async function corrections(c, o, path) {
  await c.click("Corregir reporte");
  await c.fill("Descripción", "Junto a la marquesina en sentido norte.");
  await o.visit(path);
  await o.click("Corregir reporte");
  const title = "Losetas levantadas en el paso de peatones";
  await o.fill("Título", title);
  await o.expectResponse(path, "PATCH", 200, () => o.click("Guardar corrección"));
  await o.see("Corrección guardada.");
  await c.expectResponse(path, "PATCH", 412, () => c.click("Guardar corrección"));
  await c.click("Consultar la versión actual");
  await c.click("Revisar mi borrador");
  assert.equal(await c.field("Título").inputValue(), title);
  assert.equal(await c.field("Descripción").inputValue(), "Junto a la marquesina en sentido norte.");
  await c.expectResponse(path, "PATCH", 200, () => c.click("Confirmar corrección"));
  await c.see("Corrección guardada.");
  console.log("OK · dos editores, conflicto 412 y revisión explícita del borrador");
}
async function review(o, path, decision, reason, first = false) {
  await o.visit(path);
  await o.click("Revisar reporte");
  await o.select("Decisión", decision);
  if (first) await o.select("Categoría de la incidencia", category);
  if (reason) await o.fill("Motivo", reason);
  await o.click(
    { VALIDATE: "Validar reporte", REQUEST_INFORMATION: "Pedir información", REJECT: "Rechazar reporte" }[
      decision
    ]
  );
  const result = await o.expectResponse(path + "/reviews", "POST", 201, () => o.click("Confirmar decisión"));
  const body = result.request().postDataJSON();
  assert.equal("categoryId" in body, first);
  assert.equal("expectedIncidentVersion" in body, first);
  await o.see(
    decision === "VALIDATE"
      ? "Reporte validado."
      : decision === "REJECT"
        ? "Reporte rechazado."
        : /Solicitud registrada/
  );
}
async function merge(o, source, targetId) {
  const path = "/reports/" + source.reportId;
  await o.visit(path);
  await o.expectResponse(path + "/duplicate-candidates", "GET", 200, () => o.click("Reporte · Duplicados"));
  await o.fill("ID de incidencia de destino", targetId);
  await o.click("Consultar destino");
  await o.click("Cambiar asociación");
  const result = await o.expectResponse(path + "/incident", "PUT", 200, () => o.click("Asociar reporte"));
  assert.equal((await result.json()).incidentId, targetId);
  await o.see(/Reporte asociado a la incidencia/);
}
async function detail(actor, button) {
  await actor.click(button);
  await actor.button("Ver detalle").first().click();
  const dialog = actor.page.getByRole("dialog");
  await dialog.getByText(/^ID · [0-9a-f-]{36}$/i).waitFor();
  await actor.button("Cerrar ventana").waitFor();
  await actor.page.keyboard.press("Escape");
  await actor.button("Cerrar ventana").waitFor({ state: "hidden" });
}

async function route(o, a, path) {
  await o.visit(path);
  await o.click("Fijar prioridad");
  await o.select("Nueva prioridad", "HIGH");
  const notes = "Paso frecuentado con riesgo de caída.";
  await o.fill("Justificación", notes);
  await a.visit(path);
  await a.click("Fijar prioridad");
  await a.select("Nueva prioridad", "MEDIUM");
  await a.fill("Justificación", "El paso se ha señalizado.");
  await a.expectResponse(path + "/priority-decisions", "POST", 201, () => a.click("Guardar prioridad"));
  await o.expectResponse(path + "/priority-decisions", "POST", 409, () => o.click("Guardar prioridad"));
  await o.click("Comprobar estado");
  await o.click("Revisar con la nueva versión");
  assert.equal(await o.field("Justificación").inputValue(), notes);
  await o.select("Nueva prioridad", "HIGH");
  await o.expectResponse(path + "/priority-decisions", "POST", 201, () => o.click("Guardar prioridad"));
  await o.click("Derivar");
  await o.select("Departamento de destino", { label: "Zonas verdes · Demo" });
  await o.fill("Motivo", "Posible daño causado por las raíces.");
  await o.expectResponse(path + "/department", "PUT", 200, () => o.click("Confirmar destino"));
  await o.click("Transferir");
  await o.select("Departamento de destino", department);
  await o.fill("Motivo", "Reparación del pavimento de la acera.");
  await o.expectResponse(path + "/department", "PUT", 200, () => o.click("Confirmar destino"));
  await o.see("Departamento actualizado.");
  await detail(o, "Incidencia · Derivaciones");
  await detail(o, "Incidencia · Prioridad");
  await o.click("Incidencia · Comentarios");
  await o.click("Visibilidad · Público");
  await o.fill("Comentario", "Reparación planificada para la acera.");
  await o.click("Publicar comunicado");
  await o.expectResponse(path + "/comments", "POST", 201, () => o.click("Publicar"));
  await o.see(/Comunicado publicado/);
  console.log("OK · versión obsoleta 409, prioridad, derivación, transferencia y comentario público");
}

async function makeTeam(coordinator) {
  const path = "/departments/" + department;
  await coordinator.visit(path);
  await coordinator.click("Nuevo equipo");
  const code = "B" + Date.now();
  await coordinator.fill("Nombre", "Brigada de aceras " + code);
  await coordinator.fill("Código", code);
  const response = await coordinator.expectResponse(path + "/teams", "POST", 201, () =>
    coordinator.click("Crear")
  );
  const team = (await response.json()).id;
  await coordinator.click("Incorporar persona");
  await coordinator.select("Personal técnico elegible", { index: 1 });
  await coordinator.expectResponse(path + "/teams/" + team + "/members", "POST", 201, () =>
    coordinator.click("Incorporar al equipo")
  );
  await coordinator.see("Persona incorporada al equipo.");
  return team;
}
async function assign(d, path, team) {
  await d.click(team ? "Sustituir asignación" : "Asignar trabajo");
  if (team) {
    await d.click("Destino · Equipo");
    await d.select("Equipo", team);
  } else await d.select("Personal técnico", technician);
  await d.fill(
    "Motivo",
    team ? "Hace falta señalizar y nivelar en equipo." : "Revisar el pavimento junto a la parada."
  );
  const response = await d.expectResponse(path + "/assignments", "POST", 201, () =>
    d.click("Confirmar asignación")
  );
  assert.equal("expectedAssignmentId" in response.request().postDataJSON(), !!team);
  await d.see(team ? /Asignación sustituida/ : /Trabajo asignado. Falta/);
  return (await response.json()).id;
}
async function execute(t, path, job, reportPath) {
  await t.visit("/assigned");
  await t.click("Por aceptar");
  await t.page
    .locator('a[href^="' + path + '"]')
    .first()
    .click();
  await t.button("Aceptar trabajo").waitFor();
  assert.equal(await t.button("Incidencia · Prioridad").count(), 0);
  assert.equal(await t.button("Incidencia · Derivaciones").count(), 0);
  await t.accessibility();
  if (reportPath) {
    await t.page
      .locator('a[href^="' + reportPath + '"]')
      .first()
      .click();
    await t.see("Historial del reporte");
    assert.equal(await t.text("Informante").count(), 0);
    assert.equal(await t.button("Corregir reporte").count(), 0);
    await t.link("Incidencia").click();
    await t.click("Incidencia · Comentarios");
    assert.equal(await t.button("Visibilidad · Público").count(), 0);
    await t.fill("Comentario", "Coordinación interna del corte del paso.");
    await t.expectResponse(path + "/comments", "POST", 201, () => t.click("Añadir comentario interno"));
    await t.see(/Comentario interno añadido/);
  }
  await t.click("Aceptar trabajo");
  await t.expectResponse(path + "/assignments/" + job + "/acceptance", "POST", 200, () =>
    t.click("Confirmar aceptación")
  );
  await t.button("Iniciar trabajo").waitFor();
  await t.click("Incidencia · Fotos del trabajo");
  await t.button("Elegir fotografía").waitFor();
  await t.click("Iniciar trabajo");
  await t.expectResponse(path + "/status-changes", "POST", 201, () => t.click("Confirmar inicio"));
  await t.click("Resolver incidencia");
  await t.fill("Notas de resolución", "La superficie se ha nivelado y comprobado.");
  await t.expectResponse(path + "/status-changes", "POST", 201, () => t.click("Confirmar resolución"));
  await t.see(/Resolución registrada/);
  await t.page.waitForURL(/\/assigned$/);
  await t.expectResponse(path, "GET", 404, () => t.visit(path));
  await t.see(/El recurso no existe/);
}

suite(async (open) => {
  const c = await open(375, 812);
  await c.login("citizen", "/reports", "k6");
  await c.click("Siguiente");
  await c.see("Página 2");
  await c.click("Anterior");
  await c.see("Página 1");
  const original = await create(c, "Desnivel en el paso de peatones");
  const path = "/incidents/" + original.incidentId;
  const reportPath = "/reports/" + original.reportId;
  await c.expectResponse(reportPath + "/attachments", "GET", 200, () => c.click("Reporte · Fotografías"));
  await c.see("0 de 5 fotografías activas");
  await c.button("Elegir fotografía").waitFor();
  await c.click("Reporte · Seguimiento");
  const o = await open();
  await o.login("operator", "/review");
  await o.click("Siguiente");
  await o.button("Anterior").click();
  await o.click("Estado · Sin revisar");
  await o.click("Más filtros");
  await o.fill("ID de incidencia", original.incidentId);
  const localDay = await o.page.evaluate((instant) => {
    const d = new Date(instant);
    return [d.getFullYear(), d.getMonth() + 1, d.getDate()].map((n) => String(n).padStart(2, "0")).join("-");
  }, original.createdAt);
  await o.fill("Desde (hora local)", localDay);
  await o.fill("Hasta (hora local)", localDay);
  const filtered = await o.expectResponse("/reports", "GET", 200, () => o.click("Aplicar filtros"), "8080", {
    incidentId: original.incidentId,
  });
  const dates = new URL(filtered.url()).searchParams;
  assert.ok(Date.parse(dates.get("createdFrom")) <= Date.parse(original.createdAt));
  assert.ok(Date.parse(dates.get("createdTo")) >= Date.parse(original.createdAt));
  await o.see("1 resultado");
  await o.accessibility();
  await corrections(c, o, reportPath);
  await review(o, reportPath, "REQUEST_INFORMATION", "Indica el sentido de la parada.");
  await c.visit(reportPath);
  await c.click("Responder");
  await c.fill("Respuesta", "En la acera que conduce al centro.");
  await c.expectResponse(reportPath + "/information-responses", "POST", 201, () =>
    c.click("Enviar respuesta")
  );
  await c.see(/Respuesta enviada/);
  await detail(c, "Reporte · Respuestas");
  await review(o, reportPath, "VALIDATE", "", true);
  await detail(o, "Reporte · Revisiones");
  const second = await create(c, "Otro aviso del acceso a la parada");
  await merge(o, second, original.incidentId);
  await review(o, "/reports/" + second.reportId, "VALIDATE", "");
  const rejected = await create(c, "Otra señal en el mismo cruce");
  await review(o, "/reports/" + rejected.reportId, "REJECT", "La señal se encuentra en buen estado.");
  console.log(
    "OK · cursor personal, filtros y página global, revisión, respuesta, validaciones, rechazo y reasociación"
  );

  const a = await open();
  await a.login("admin", "/incidents");
  const own = await create(o, "Bordillo hundido frente al centro cívico");
  await o.button("Corregir reporte").waitFor();
  assert.equal(await o.button("Revisar reporte").count(), 0);
  await review(a, "/reports/" + own.reportId, "VALIDATE", "", true);
  await o.visit("/incidents/" + own.incidentId);
  await o.see(/Tienes un reporte propio sin rechazar/);
  assert.equal(await o.button("Fijar prioridad").count(), 0);
  await o.click("Incidencia · Comentarios");
  await o.field("Comentario").waitFor();
  assert.equal(await o.button("Visibilidad · Público").count(), 0);
  console.log("OK · el operador conserva su ámbito ciudadano sin revisar ni decidir en su propio caso");
  await route(o, a, path);
  await o.close();
  const d = await open(768, 1024);
  await d.login("coordinator", "/departmental");
  await d.page
    .locator('a[href^="' + path + '"]')
    .first()
    .waitFor();
  await d.click("Filtros");
  await d.select("Departamento", department);
  await d.select("Estado", "ASSIGNED_TO_DEPARTMENT");
  const inbox = await d.expectResponse("/incidents/departmental", "GET", 200, () =>
    d.click("Aplicar filtros")
  );
  const query = new URL(inbox.url()).searchParams;
  assert.equal(query.get("departmentId"), department);
  assert.equal(query.get("status"), "ASSIGNED_TO_DEPARTMENT");
  await d.page
    .locator('a[href^="' + path + '"]')
    .first()
    .waitFor();
  await d.accessibility();
  const team = await makeTeam(d);
  await d.visit(path);
  await assign(d, path);
  const collective = await assign(d, path, team);
  await d.button("Retirar asignación").waitFor();
  await detail(d, "Incidencia · Asignaciones");
  await d.button("Ver fotografías").last().click();
  await d.see("Fotografías del trabajo anterior");
  await detail(d, "Incidencia · Estados");
  const t = await open(360, 800);
  await t.login("technician", "/assigned");
  await execute(t, path, collective, reportPath);
  console.log(
    "OK · sustitución por equipo, historial, lectura redactada, aceptación, ejecución, resolución y pérdida de acceso"
  );

  await d.visit(path);
  await d.click("Reabrir");
  await d.fill("Motivo", "Comprobar el asentamiento del pavimento.");
  await d.expectResponse(path + "/status-changes", "POST", 201, () => d.click("Confirmar reapertura"));
  const old = await assign(d, path);
  await d.click("Retirar asignación");
  await d.fill("Motivo", "A la espera del secado del firme.");
  await d.expectResponse(path + "/assignments/" + old + "/termination", "POST", 200, () =>
    d.click("Retirar asignación")
  );
  await d.button("Asignar trabajo").waitFor();
  assert.equal(await d.button("Cambiar prioridad").count(), 0);
  const individual = await assign(d, path);
  await execute(t, path, individual);
  await t.close();
  await a.visit(path);
  await a.click("Cerrar incidencia");
  await a.fill("Motivo", "Inspección final satisfactoria.");
  await a.expectResponse(path + "/status-changes", "POST", 201, () => a.click("Cerrar incidencia"));
  await a.see("Incidencia cerrada.");
  await detail(a, "Incidencia · Comentarios");
  await a.see("Coordinación interna del corte del paso.");
  assert.equal(await a.field("Comentario").count(), 0);
  await a.close();
  await d.close();
  console.log("OK · reapertura, retirada, nueva asignación, resolución individual y cierre definitivo");

  await c.visit(reportPath);
  await c.see("Cerrada");
  await c.click("Reporte · Comunicados");
  await c.see("Reparación planificada para la acera.");
  assert.equal(await c.text("Coordinación interna del corte del paso.").count(), 0);
  assert.equal(await c.link("Abrir incidencia").count(), 0);
  await c.expectResponse(path, "GET", 404, () => c.visit(path));
  await c.see(/El recurso no existe/);
  for (const restricted of ["/review", "/audit", "/users", "/departmental", "/assigned"]) {
    await c.visit(restricted);
    await c.see("Acceso restringido");
  }
  await c.close();
  const auditor = await open();
  await auditor.login("auditor", "/audit");
  await auditor.see("Eventos recibidos");
  await auditor.accessibility();
  await auditor.page.setViewportSize({ width: 320, height: 760 });
  await auditor.button("Auditoría · Eventos").waitFor();
  await auditor.layout();
  const edge = await auditor.field("Hasta (UTC)").boundingBox();
  const queryButton = await auditor.button("Consultar").boundingBox();
  assert.ok(queryButton.x + queryButton.width <= edge.x + edge.width + 1);
  await auditor.page.setViewportSize({ width: 1440, height: 950 });
  await auditor.see("Eventos recibidos");
  await auditor.click("Más filtros");
  await auditor.fill("ID de reporte", original.reportId);
  const events = await auditor.expectResponse(
    "/audit-events",
    "GET",
    200,
    () => auditor.click("Consultar"),
    "8081"
  );
  const latest = (await events.json()).data[0];
  const iso = new Date(latest.occurredAt).toISOString();
  const day = iso.slice(0, 10).split("-").reverse().join("/");
  const link = auditor.page.locator('a[href="/audit/' + latest.id + '"]');
  await link.getByText(day + " · " + iso.slice(11, 16) + " UTC").waitFor();
  await link.click();
  await auditor.see("ID de evento");
  await auditor.link("Auditoría").last().click();
  await auditor.see("Filtros (1)");
  await auditor.page.setViewportSize({ width: 390, height: 844 });
  const firstEvent = auditor.page.locator('a[href^="/audit/"]').first();
  const id = (await firstEvent.getAttribute("href")).split("/").at(-1);
  await firstEvent.getByText("#" + id.slice(-8).toUpperCase(), { exact: false }).waitFor();
  await auditor.click("Auditoría · Estadísticas");
  await auditor.click("Agrupar por · Acciones");
  await auditor.see("REPORT_CREATED");
  await auditor.accessibility();
  await auditor.close();
  console.log("OK · seguimiento ciudadano, denegaciones, panel de auditoría, filtros, estadísticas y evento");
});
