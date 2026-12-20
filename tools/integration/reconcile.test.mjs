import assert from "node:assert/strict";
import test from "node:test";
import { sameDelivery, verifyPair } from "./reconcile.mjs";

const fields = { schemaVersion: 2, source: "urbanpulse-backend", details: { version: "0" },
  occurredAt: "2026-11-14T12:00:00Z", incidentId: "incident", actorUserId: "actor",
  requestId: "019b0000-0000-4000-8000-000000000003" };
const incident = { ...fields, id: "019b0000-0000-7000-8000-000000000001",
  action: "INCIDENT_CREATED", resourceType: "INCIDENT", resourceId: "incident" };
const created = { ...fields, id: "019b0000-0000-7000-8000-000000000002",
  action: "REPORT_CREATED", resourceType: "REPORT", reportId: "report", resourceId: "report" };
const check = values => verifyPair(values,
  { reportId: "report", incidentId: "incident", createdAt: fields.occurredAt }, "actor");

test("el alta exige dos hechos distintos y todos sus vínculos", () => {
  assert.equal(check([incident, created]), created);
  assert.throws(() => check([created]));
  for (const patch of [{ id: created.id }, { action: created.action }, { incidentId: "other" },
    { actorUserId: "other" }, { requestId: "019b0000-0000-4000-8000-000000000004" }]) {
    assert.throws(() => check([{ ...incident, ...patch }, created]));
  }
});

test("igual cantidad con otra huella y dos conjuntos vacíos fallan", () => {
  const initial = "2|" + "a".repeat(64);
  sameDelivery(initial, initial);
  assert.throws(() => sameDelivery(initial, "2|" + "b".repeat(64)));
  assert.throws(() => sameDelivery("0|", "0|"));
});
