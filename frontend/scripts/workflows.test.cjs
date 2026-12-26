require("./load-source.cjs");
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { permissions } = require("../src/services/permissions.ts");
const { loadIdentity, scopeKey } = require("../src/services/identity.ts");
const { ApiError } = require("../src/services/http.ts");
const { reviewRequest, canMove, reassociation } = require("../src/features/reports/review-model.ts");
const {
  reportFields,
  categoryEditable,
  rebaseReport,
  newReport,
} = require("../src/features/reports/report-form.ts");
const { catalogFields, catalogBody, rebaseFields } = require("../src/features/organization/catalog-model.ts");
const { actionsFor, checkCase, inTeam } = require("../src/features/incidents/case-access.ts");
const { emptyDraft, command, commentBody } = require("../src/features/incidents/commands.ts");

const id = (n) => "01230000-0000-7000-8000-" + String(n).padStart(12, "0");
const unit = { id: id(2), active: true, name: "Conservación" };
const technical = { id: id(3), department: unit, role: "TECHNICIAN", leftAt: null };
const member = { ...technical, id: id(4), role: "DEPARTMENT_COORDINATOR" };
const user = { id: id(1), active: true, emailVerified: true, roles: ["CITIZEN"], memberships: [] };
const coordinator = { ...user, memberships: [member] };
const tech = { ...user, memberships: [technical] };
const staff = { ...user, roles: ["CITIZEN", "OPERATOR"] };
const admin = { ...user, roles: ["ADMIN", "AUDITOR", "CITIZEN"] };
const category = { active: true, id: id(5), name: "Cabinas" };
const report = {
  reportId: id(6),
  incidentId: id(7),
  title: "Tapa rota",
  description: "Hay una arista peligrosa.",
  status: "REPORTED",
  reporter: { id: id(8) },
  location: { coordinates: { latitude: 36.7, longitude: -4.4 } },
  createdAt: "2026-03-01T10:00:00Z",
  associatedAt: "2026-03-01T10:00:00Z",
  version: 2,
  incidentVersion: 7,
  validatedReportCount: 0,
};
const origin = {
  incidentId: report.incidentId,
  version: 7,
  validatedReportCount: 0,
  reportCount: 1,
  status: "PENDING",
};
const queue = {
  ...origin,
  version: 9,
  priority: "HIGH",
  assignedDepartment: unit,
  status: "ASSIGNED_TO_DEPARTMENT",
  validatedReportCount: 1,
  category,
};
const active = {
  ...queue,
  status: "WORK_ASSIGNED",
  currentAssignment: { id: id(9), departmentMembershipId: technical.id, accepted: false },
};
const team = { ...active, currentAssignment: { id: id(10), teamId: id(11), accepted: true } };
const checks = { interested: false, executes: false, distributed: false, pendingReviews: false };
const executor = { ...checks, executes: true, distributed: true };
const signals = () => new AbortController().signal;

test("La identidad paginada acumula ambos ámbitos y distingue otra cuenta con los mismos roles", async () => {
  const requests = [];
  const api = async (path, { query }) => {
    requests.push([path, query]);
    if (path === "/users/me") return { data: admin };
    return {
      data: query.cursor
        ? { data: [technical], pagination: { nextCursor: null } }
        : { data: [member], pagination: { nextCursor: "second" } },
    };
  };
  const identity = await loadIdentity(api);
  assert.equal(requests.length, 3);
  assert.deepEqual(requests[2], [
    "/users/me/department-memberships",
    { active: true, pageSize: 100, cursor: "second" },
  ]);
  const result = permissions(identity);
  assert.ok(result.coordinates(unit.id) && result.technician(unit.id) && result.admin && result.audit);
  assert.equal(result.coordinates(id(91)), false);
  assert.notEqual(scopeKey(identity), scopeKey({ ...identity, id: id(90) }));
  assert.notEqual(scopeKey(identity), scopeKey(admin));
});
test("Las cuentas pendientes o inactivas no entran y un cursor repetido no abre un ámbito parcial", async () => {
  assert.equal(
    await loadIdentity(async () => {
      throw new ApiError(403, "EMAIL_NOT_VERIFIED");
    }),
    null
  );
  await assert.rejects(
    loadIdentity(async () => ({ data: { ...user, active: false } })),
    { status: 401 }
  );
  await assert.rejects(
    loadIdentity(async (p) => ({
      data: p === "/users/me" ? user : { data: [], pagination: { nextCursor: "x" } },
    })),
    { code: "INVALID_RESPONSE" }
  );
  const access = permissions({
    ...user,
    memberships: [
      { ...member, leftAt: "yesterday" },
      { ...technical, department: { ...unit, active: false } },
    ],
  });
  assert.equal(access.coordination.length + access.technical.length, 0);
});
test("Crear omite la categoría ausente y usa el punto sugerido, sin inventar prioridad ni estado", () => {
  assert.deepEqual(newReport(reportFields(report)), {
    title: report.title,
    description: report.description,
    coordinates: report.location.coordinates,
  });
  assert.throws(() => newReport({ ...reportFields(report), title: "xx" }));
  assert.throws(() => newReport({ ...reportFields(report), categoryId: "123" }));
});
test("Los cambios del servidor y el borrador se comparan campo a campo antes de repetir una corrección", () => {
  const current = { ...report, title: "Cambio ajeno", description: "Descripción corregida", category };
  const draft = {
    ...reportFields(report),
    title: "Mi título",
    position: { latitude: "36.755", longitude: "-4.325", accuracy: "" },
  };
  assert.deepEqual(rebaseReport(report, current, draft), {
    ...draft,
    description: current.description,
    categoryId: category.id,
  });
  assert.equal(categoryEditable(report, true, origin), true);
  assert.equal(categoryEditable(report, true, { ...origin, reportCount: 2 }), false);
  assert.equal(categoryEditable({ ...report, associatedAt: "2026-03-02" }, false), false);
  assert.equal(categoryEditable({ ...report, incidentVersion: undefined }, false), false);
});
test("Solo la primera validación lleva clasificación y versión de incidencia", () => {
  assert.deepEqual(reviewRequest(report, "VALIDATE", "", category.id), {
    decision: "VALIDATE",
    expectedReportVersion: 2,
    expectedIncidentVersion: 7,
    categoryId: category.id,
  });
  assert.deepEqual(reviewRequest({ ...report, validatedReportCount: 1 }, "VALIDATE", "", category.id), {
    decision: "VALIDATE",
    expectedReportVersion: 2,
  });
  assert.throws(() => reviewRequest(report, "VALIDATE", "", ""));
  assert.throws(() =>
    reviewRequest({ ...report, validatedReportCount: undefined }, "VALIDATE", "", category.id)
  );
  const pending = { ...report, status: "AWAITING_INFORMATION" };
  assert.throws(() => reviewRequest(pending, "REQUEST_INFORMATION", "Más datos", ""));
  assert.deepEqual(reviewRequest(pending, "REJECT", " Motivo ", ""), {
    decision: "REJECT",
    expectedReportVersion: 2,
    reason: "Motivo",
  });
});
test("Reasociar conserva las tres versiones y los dos identificadores del expediente", () => {
  const target = { ...origin, incidentId: id(22), version: 13 };
  const validated = { ...report, status: "VALIDATED" };
  assert.equal(canMove(report, { ...origin, reportCount: 2 }), false);
  assert.equal(canMove({ ...report, status: "REJECTED" }, origin), false);
  assert.throws(() => reassociation(validated, origin, target, ""));
  assert.throws(() => reassociation(report, origin, { ...target, status: "RESOLVED" }, ""));
  assert.throws(() => reassociation(report, { ...origin, version: 8 }, target, ""));
  assert.deepEqual(reassociation(validated, origin, target, category.id), {
    expectedReportVersion: 2,
    expectedSourceIncidentVersion: 7,
    expectedTargetIncidentVersion: 13,
    sourceIncidentId: origin.incidentId,
    incidentId: target.incidentId,
    categoryId: category.id,
  });
  assert.equal(Object.hasOwn(reassociation(report, origin, target, category.id), "categoryId"), false);
});
test("Catálogos y equipos omiten campos sin cambios, incluyen versión de equipo y conservan cambios ajenos", () => {
  const original = { name: "Cuadrilla", code: "BR_1", active: true, description: "Primera", version: 3 };
  const draft = { ...catalogFields(original), description: "" };
  assert.deepEqual(catalogBody("teams", draft, original), { description: "", expectedVersion: 3 });
  assert.throws(() => catalogBody("teams", catalogFields(original), original));
  assert.throws(() => catalogBody("departments", { ...draft, code: "a b" }));
  assert.deepEqual(catalogBody("categories", draft), { name: original.name, active: true });
  assert.deepEqual(rebaseFields(original, { ...original, name: "Nuevo equipo" }, draft), {
    ...draft,
    name: "Nuevo equipo",
  });
});
test("Prioridad, derivación y transferencia distinguen revisión, facultad global e historial", () => {
  assert.deepEqual(actionsFor(staff, origin, checks).available, []);
  const pending = { ...origin, validatedReportCount: 1, priority: "LOW" };
  assert.deepEqual(actionsFor(staff, pending, checks).available, ["refer", "priority"]);
  assert.deepEqual(actionsFor(staff, pending, { ...checks, pendingReviews: true }).available, ["priority"]);
  assert.deepEqual(actionsFor(staff, queue, checks).available, ["transfer"]);
  assert.deepEqual(actionsFor(coordinator, queue, checks).available, ["assign", "priority"]);
  assert.deepEqual(actionsFor(admin, queue, { ...checks, distributed: true }).available, ["assign"]);
  assert.deepEqual(actionsFor(admin, queue, { ...checks, interested: true }).available, []);
  assert.equal(actionsFor(admin, queue, { ...checks, interested: true }).publicComment, false);
  assert.deepEqual(actionsFor(admin, queue).available, []);
});
test("El interés propio puede estar en la segunda página. Los rechazados se excluyen", async () => {
  const routes = [];
  const api = async (path, { query }) => {
    routes.push(path);
    if (path.endsWith("assignments")) return { data: { data: [{}] } };
    if (query.cursor) return { data: { data: [report], pagination: { nextCursor: null } } };
    return { data: { data: [{ ...report, status: "REJECTED" }], pagination: { nextCursor: "next" } } };
  };
  const values = await checkCase(api, admin, queue, signals());
  assert.equal(values.distributed, true);
  assert.equal(values.interested, true);
  assert.equal(routes.filter((p) => p === "/reports/mine").length, 2);
});
test("Comprobar la ejecución de un actor con permisos acumulados usa la adscripción vigente", async () => {
  const both = { ...admin, memberships: [technical] };
  const api = async (path, { query }) => ({
    data: path.endsWith("/members")
      ? { data: query.page === 1 ? [] : [{ userId: user.id, eligible: true }], pagination: { totalPages: 2 } }
      : { data: [], pagination: { nextCursor: null } },
  });
  assert.equal(await inTeam(api, unit.id, team.currentAssignment.teamId, user.id), true);
  const values = await checkCase(api, both, team, signals());
  assert.ok(values.executes);
  assert.deepEqual(actionsFor(both, team, values).available, ["start", "replace", "withdraw"]);
  const other = {
    ...active,
    currentAssignment: { ...active.currentAssignment, departmentMembershipId: id(99) },
  };
  assert.equal((await checkCase(api, both, other, signals())).executes, false);
  assert.equal(actionsFor(tech, active, checks).available.length, 0);
});
test("La ejecución individual y de equipo requiere aceptación. Al resolver cesa la ejecución", () => {
  assert.deepEqual(actionsFor(tech, active, executor).available, ["accept"]);
  assert.equal(actionsFor(tech, active, executor).upload, false);
  assert.equal(actionsFor(tech, team, executor).upload, true);
  assert.equal(actionsFor(tech, team, executor).publicComment, false);
  assert.equal(actionsFor(staff, team, checks).moderate, false);
  assert.equal(actionsFor(coordinator, team, checks).moderate, true);
  assert.deepEqual(actionsFor(tech, { ...team, status: "IN_PROGRESS" }, executor).available, ["resolve"]);
  const resolved = { ...queue, status: "RESOLVED" };
  assert.deepEqual(actionsFor(tech, resolved, checks).available, []);
  assert.deepEqual(actionsFor(admin, resolved, { ...checks, lastResolver: admin.id }).available, ["reopen"]);
  assert.deepEqual(
    actionsFor(admin, resolved, { ...checks, lastResolver: id(23), pendingReviews: true }).available,
    ["reopen"]
  );
  assert.deepEqual(actionsFor(admin, resolved, { ...checks, lastResolver: id(23) }).available, [
    "close",
    "reopen",
  ]);
  assert.equal(actionsFor(admin, { ...resolved, status: "CLOSED" }, checks).publicComment, false);
});
test("Las órdenes transmiten solo los campos de su variante y la versión observada", () => {
  const draft = {
    ...emptyDraft(queue),
    recipient: id(16),
    notes: " Necesario ",
    priority: "LOW",
    department: id(23),
  };
  const version = { expectedIncidentVersion: 9 };
  assert.deepEqual(command(queue, "assign", draft).body, {
    ...version,
    technicianId: id(16),
    reason: "Necesario",
  });
  assert.deepEqual(command(active, "replace", { ...draft, target: "team" }).body, {
    ...version,
    teamId: id(16),
    reason: "Necesario",
    expectedAssignmentId: id(9),
  });
  assert.throws(() => command(active, "assign", draft));
  assert.deepEqual(command(active, "accept", draft).body, version);
  assert.deepEqual(command(active, "withdraw", draft).body, { ...version, reason: "Necesario" });
  assert.deepEqual(command(team, "start", draft).body, {
    ...version,
    assignmentId: id(10),
    toStatus: "IN_PROGRESS",
  });
  assert.deepEqual(command(team, "resolve", draft).body, {
    ...version,
    assignmentId: id(10),
    toStatus: "RESOLVED",
    resolutionNotes: "Necesario",
  });
  assert.deepEqual(command(queue, "reopen", draft).body, {
    ...version,
    toStatus: "ASSIGNED_TO_DEPARTMENT",
    reason: "Necesario",
  });
  assert.deepEqual(command(queue, "close", draft).body, {
    ...version,
    toStatus: "CLOSED",
    reason: "Necesario",
  });
  assert.deepEqual(command(queue, "priority", draft).body, {
    ...version,
    priority: "LOW",
    justification: "Necesario",
  });
  assert.throws(() => command(queue, "priority", { ...draft, priority: "HIGH" }));
  assert.deepEqual(command(queue, "transfer", draft).body, {
    ...version,
    departmentId: id(23),
    reason: "Necesario",
  });
  assert.equal(command(origin, "refer", draft).body.categoryId, category.id);
  assert.throws(() => command(active, "replace", { ...draft, notes: "a".repeat(1001) }));
  assert.throws(() => command(team, "resolve", { ...draft, notes: "a".repeat(5001) }));
});
test("Comentarios separados de las versiones y sin caracteres de control", () => {
  assert.deepEqual(commentBody(" Hola ", "INTERNAL"), { visibility: "INTERNAL", body: "Hola" });
  assert.throws(() => commentBody("a\nb", "PUBLIC"));
  assert.throws(() => commentBody("a".repeat(4001), "PUBLIC"));
  assert.equal(commentBody("🌊".repeat(4000), "PUBLIC").visibility, "PUBLIC");
});
