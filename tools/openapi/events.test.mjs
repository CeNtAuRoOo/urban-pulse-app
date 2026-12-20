// Misma implementación de JSON Schema y formatos que el árbol bloqueado de Redocly.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import Ajv2020 from '@redocly/ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import YAML from 'yaml';

function read(file) {
  const schema = file.endsWith('.schema');
  const path = new URL('../../docs/events/' + file + (schema ? '.yaml' : '.json'), import.meta.url);
  const source = readFileSync(path, 'utf8');
  return schema ? YAML.parse(source) : JSON.parse(source);
}
function compile(schema) {
  const ajv = new Ajv2020({strictTypes: false});
  addFormats(ajv);
  return ajv.compile(schema);
}
const v1 = compile(read('event-v1.schema'));
const v2 = compile(read('event-v2.schema'));

test('contratos de ejemplo e indicadores de edición antes y después de ampliar v2', () => {
  for (const name of ['report-created', 'reassociation']) {
    assert.ok(v1(read('examples/' + name)));
    assert.ok(!v2(read('examples/' + name)));
  }
  for (const name of ['invalid-version', 'invalid-sensitive-field']) {
    assert.ok(!v1(read('examples/' + name)));
    assert.ok(!v2(read('examples/' + name)));
  }
  const old = read('examples/category-updated-v2');
  const current = read('examples/category-renamed-v2');
  const reference = read('event-v2.schema');
  // La regla original de CATEGORY_UPDATED solo conocía active y previousActive.
  const category = reference.allOf.find(rule => rule.if.properties.action.const === 'CATEGORY_UPDATED');
  const fields = category.then.properties.details.properties;
  delete fields.nameChanged;
  delete fields.descriptionChanged;
  const previous = compile(reference);
  assert.ok(previous(old));
  assert.ok(!previous(current));
  assert.ok(v2(old));
  assert.ok(v2(current));
  current.details.nameChanged = 'false';
  assert.ok(!v2(current));
  current.details.nameChanged = 'true';
  current.details.codeChanged = 'true';
  assert.ok(!v2(current));
});

test('Unicode y parejas de transición dentro del esquema', () => {
  const fact = read('examples/report-created');
  fact.summary = '🧱'.repeat(500);
  assert.ok(v1(fact));
  for (const suffix of ['a','\0','\ud800']) {
    assert.ok(!v1({...fact, summary: fact.summary.slice(0, 2) + (suffix === 'a' ? fact.summary : suffix)}));
  }
  const change = read('examples/category-updated-v2');
  Object.assign(change, {action:'INCIDENT_STATUS_CHANGED', resourceType:'INCIDENT', incidentId:change.resourceId,
    details:{changeId:fact.actorUserId, fromStatus:'IN_PROGRESS', toStatus:'RESOLVED'}});
  assert.ok(v2(change));
  change.details.fromStatus = 'CLOSED';
  assert.ok(!v2(change));
  Object.assign(change.details, {fromStatus:'RESOLVED', toStatus:'ASSIGNED_TO_DEPARTMENT'});
  assert.ok(v2(change));
  change.details.assignmentId = fact.id;
  assert.ok(!v2(change));
});
