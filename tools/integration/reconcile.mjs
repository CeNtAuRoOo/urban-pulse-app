import assert from "node:assert/strict";
import { until } from "./lab.mjs";

// Misma representación canónica para las dos bases. Se excluyen solo los metadatos de transporte y de ingesta.
const origin = `select id, payload::jsonb as event from audit_outbox`;
const destination = `select id, jsonb_build_object(
    'id', id, 'schemaVersion', schema_version, 'source', source, 'action', action,
    'resourceType', resource_type, 'resourceId', resource_id, 'actorUserId', actor_user_id,
    'reportId', report_id, 'incidentId', incident_id, 'occurredAt', occurred_at,
    'requestId', request_id, 'summary', summary, 'details', details) as event from audit_events`;

function digest(rows) {
  return `select count(*), encode(sha256(convert_to(string_agg(
    jsonb_strip_nulls(event || jsonb_build_object('occurredAt',
      extract(epoch from (event->>'occurredAt')::timestamptz)))::text, chr(10) order by id), 'UTF8')), 'hex')
    from (${rows}) events`;
}

export const snapshot = sql => sql(digest(origin));
export function sameDelivery(expected, actual) {
  assert.match(expected, /^[1-9]\d*\|[a-f0-9]{64}$/);
  assert.equal(actual, expected, "No coinciden cantidad y huella de los hechos ordenados por UUID.");
}

export async function drain({ sql }) {
  await until(() => sql("select count(*) from audit_outbox where state <> 'PUBLISHED'") === "0",
    "confirmación de Outbox", 900);
  const expected = snapshot(sql);
  const count = expected.split("|")[0];
  await until(() => sql("select count(*) from audit_events", true) === count, "persistencia de auditoría", 180);
  sameDelivery(expected, sql(digest(destination), true));
  console.log("Entrega conciliada (cantidad y SHA-256)", expected);
  return expected;
}

export async function seedTwice(lab) {
  await lab.seed();
  const first = snapshot(lab.sql);
  const stamp = lab.sql("select loaded_at from dev_seed_completed");
  await lab.seed();
  assert.equal(lab.sql("select loaded_at from dev_seed_completed"), stamp);
  sameDelivery(first, snapshot(lab.sql));
  await drain(lab);
}

export function verifyPair(events, report, actor) {
  assert.equal(events.length, 2, "Falta un efecto o hay hechos adicionales.");
  const [incident, created] = events;
  assert.equal(incident.action, "INCIDENT_CREATED");
  assert.equal(incident.resourceType, "INCIDENT");
  assert.equal(incident.resourceId, report.incidentId);
  assert.equal(incident.reportId ?? null, null);
  assert.equal(created.action, "REPORT_CREATED");
  assert.equal(created.resourceType, "REPORT");
  assert.equal(created.resourceId, report.reportId);
  assert.equal(created.reportId, report.reportId);
  assert.notEqual(created.id, incident.id);
  assert.equal(created.requestId, incident.requestId);
  assert.match(created.requestId, /^[0-9a-f-]{36}$/);
  for (const event of events) {
    assert.match(event.id, /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    assert.equal(event.actorUserId, actor);
    assert.equal(event.incidentId, report.incidentId);
    assert.equal(event.occurredAt, report.createdAt);
    assert.deepEqual(event.details, { version: "0" });
    assert.equal(event.schemaVersion, 2);
    assert.equal(event.source, "urbanpulse-backend");
    assert.ok(!/privada|password|@urbanpulse/.test(JSON.stringify(event)), "Se detectó contenido privado.");
  }
  return created;
}
