import assert from "node:assert/strict";
import test from "node:test";
import { plan } from "../plan.mjs";

test("la selección parcial solo habilita los escenarios solicitados", () => {
  const cases = plan("partial", "map, duplicates,MAP");
  assert.deepEqual([...cases], ["map", "duplicates"]);
  assert.equal(cases.has("write"), false);
  assert.deepEqual([...plan("partial", "write,write")], ["write"]);
  for (const value of ["", "map,", "all", "audit,otro"]) {
    assert.throws(() => plan("partial", value));
  }
  assert.throws(() => plan("smoke", "write"));
});

test("el smoke y la aceptación incluyen la escritura y separan la exploración", () => {
  assert.deepEqual([...plan("dashboard")], ["cache-off", "cache-on"]);
  const smoke = plan("smoke");
  assert.equal(smoke.size, 7);
  assert.ok(smoke.has("write"));
  const acceptance = plan("acceptance");
  assert.equal(acceptance.size, 11);
  for (const name of smoke) assert.ok(acceptance.has(name));
  for (const name of ["load", "stress", "spike", "soak"]) {
    assert.deepEqual([...plan(name)], [name]);
    assert.ok(plan("explore").has(name));
    assert.ok(!acceptance.has(name));
  }
});
