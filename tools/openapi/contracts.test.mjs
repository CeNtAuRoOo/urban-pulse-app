// Coherencia entre las cuatro superficies HTTP, los ejemplos y el contrato que ejercita k6.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import Ajv from '@redocly/ajv';
import addFormats from 'ajv-formats';
import YAML from 'yaml';

const file = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
const [domain, audit, internal] = ['openapi', 'audit-service/openapi', 'internal/openapi']
  .map(name => YAML.parse(file('docs/api/' + name + '.yaml')));
const context = JSON.parse(file('docs/api/urban-context-service/openapi.json'));
const contracts = [domain, audit, internal, context];

function resolve(root, target) {
  if (!target?.$ref) return target;
  assert.ok(target.$ref.startsWith('#/'), target.$ref);
  return target.$ref.slice(2).split('/').reduce((value, key) => value[key], root);
}

function* operations(api) {
  for (const [path, methods] of Object.entries(api.paths)) {
    for (const [method, operation] of Object.entries(methods)) {
      if (method !== 'parameters') yield {path, method, ...operation};
    }
  }
}

test('retos, negociación y presupuestos de cuerpo en todas las operaciones', () => {
  for (const api of contracts) {
    for (const {path, method, responses, requestBody, ...op} of operations(api)) {
      const success = resolve(api, responses[200] ?? responses[201]);
      assert.ok(resolve(api, responses[401]).headers?.['WWW-Authenticate'], path);
      assert.equal(!!responses[406], !!success?.content?.['application/json'], path);
      assert.equal(!!responses[415], !!requestBody, path);
      if (['post', 'put', 'patch'].includes(method)) {
        const limit = op['x-max-body-bytes'];
        assert.ok(responses[413], path);
        if (requestBody?.content['multipart/form-data']) {
          assert.equal(limit, 11 * 1024 * 1024);
        } else {
          const identity = /^\/(auth\/|staff-invitations|users\/me\/(password-changes|staff-invitation-redemptions))/.test(path);
          assert.equal(limit, identity ? 16384 : 65536, path);
        }
      }
    }
  }
  const report = domain.paths['/reports/{reportId}'];
  assert.ok(report.get.responses[200].headers.ETag);
  assert.ok(report.get.responses[304]);
  assert.ok(!domain.paths['/reports/{reportId}/incident'].put.responses[200].headers?.ETag);
});

test('la envoltura y los límites coinciden con la estrategia de cada listado', () => {
  for (const api of [domain, audit]) {
    for (const {path, parameters = [], responses} of operations(api)) {
      const query = parameters.map(param => resolve(api, param)).filter(param => param.in === 'query');
      const has = name => query.some(param => param.name === name);
      const cursor = has('cursor');
      assert.equal(has('pageSize'), cursor || has('page'), path);
      if (!has('pageSize')) continue;
      assert.notEqual(cursor, has('page'), path);
      const size = query.find(param => param.name === 'pageSize').schema;
      assert.equal(size.default, 20, path);
      assert.equal(size.maximum, 100, path);
      const schema = responses[200].content['application/json'].schema;
      const page = resolve(api, schema);
      assert.deepEqual(page.required, ['data', 'pagination'], path);
      assert.equal(page.properties.data.maxItems, size.maximum, path);
      const meta = page.properties.pagination.$ref.split('/').at(-1);
      const metadata = domain.components.schemas[meta];
      assert.deepEqual(metadata.required, cursor ? ['pageSize', 'nextCursor']
        : ['page', 'pageSize', 'totalItems', 'totalPages'], path);
      assert.equal(metadata.properties.pageSize.maximum, size.maximum, path);
    }
  }
});

test('sesión, directorio y detalle mantienen los episodios en su recurso independiente', () => {
  const {schemas} = domain.components;
  for (const name of ['SessionUser', 'UserDTO', 'AccountSummaryDTO', 'UserSummaryDTO']) {
    assert.ok(!schemas[name].properties.departmentMemberships);
    assert.equal(schemas[name].additionalProperties, false);
  }
  assert.ok(!schemas.SessionUser.properties.email && !schemas.AccountSummaryDTO.properties.email);
  for (const scope of ['me', '{userId}']) {
    const route = domain.paths['/users/' + scope + '/department-memberships'];
    assert.equal(route.get.responses[200].content['application/json'].schema.$ref,
      '#/components/schemas/MembershipPage');
  }
});

test('ejemplos de mensajes completos frente a los esquemas incluidos en el contrato', () => {
  // Los esquemas reutilizados por auditoría están incluidos en el bundle público.
  const ajv = new Ajv({strictTypes: false, strictSchema: false, allErrors: true});
  addFormats(ajv);
  for (const api of contracts) {
    const schemas = {...domain.components.schemas, ...api.components.schemas};
    const checked = new Set();
    function check(schema, example, path) {
      const input = JSON.stringify({components: {schemas}, ...schema})
        .replaceAll(/\.\.\/backend\/components\/schemas\/[a-z-]+\.yaml#\//g, '#/components/schemas/');
      const validate = ajv.compile(JSON.parse(input));
      assert.ok(validate(example), path + ' ' + JSON.stringify(validate.errors));
    }
    for (const {path, requestBody, responses} of operations(api)) {
      for (const message of [requestBody, ...Object.values(responses)]) {
        const media = resolve(api, message)?.content?.['application/json'];
        if (!media || checked.has(media)) continue;
        if (media.example) check(media.schema, media.example, path);
        for (const [name, example] of Object.entries(media.examples ?? {})) {
          check(media.schema, example.value, path + ' ' + name);
        }
        if (media.example || media.examples) checked.add(media);
      }
    }
    assert.ok(checked.size, api.info.title);
  }
});

test('las respuestas de referencia de k6 coinciden con los ejemplos públicos', () => {
  const response = path => domain.paths[path].get.responses[200].content['application/json'];
  const map = response('/map/incidents').examples;
  for (const [name, example] of [
    ['maps-owner', map.validatedOwner.value],
    ['maps-incident', map.publicIncident.value],
    ['report-routed', response('/reports/{reportId}').example],
  ]) {
    assert.deepEqual(JSON.parse(file('k6/fixtures/' + name + '.json')), example, name);
  }
});

test('el catálogo pertenece a contexto y usa la autorización interna de lectura', () => {
  assert.ok(!domain.paths['/urban-assets']);
  const reader = internal.paths['/context-access/me'].get;
  const subject = reader.responses[200].content['application/json'].schema;
  assert.deepEqual(reader.security ?? internal.security, [{serviceKey: [], bearerAuth: []}]);
  assert.deepEqual(subject.required, ['userId']);
  assert.deepEqual(Object.keys(subject.properties), ['userId']);
  assert.equal(subject.properties.userId.format, 'uuid');
  assert.equal(subject.additionalProperties, false);
  assert.ok(internal.paths['/audit-access/me'].get);
  const items = context.paths['/api/v1/urban-assets'].get;
  const params = Object.fromEntries(items.parameters.map(p => [p.name, p.schema]));
  assert.equal(params.pageSize.maximum, 500);
  assert.equal(params.pageSize.default, 20);
  assert.equal(params.radiusMeters.anyOf[0].maximum, 5000);
  assert.equal(params.radiusMeters.anyOf[0].minimum, 1);
  const [page, nearby] = items.responses[200].content['application/json'].schema.anyOf;
  assert.deepEqual(resolve(context, page).required, ['data', 'pagination']);
  assert.deepEqual(resolve(context, nearby).required, ['data', 'hasMore']);
  assert.equal(resolve(context, nearby).properties.data.maxItems, 500);
  const detail = context.paths['/api/v1/urban-assets/{assetId}'].get.responses[200].content['application/json'];
  const asset = resolve(context, detail.schema);
  for (const result of [page, nearby]) {
    assert.equal(resolve(context, resolve(context, result).properties.data.items), asset);
  }
  assert.equal(asset.additionalProperties, false);
  for (const field of ['address', 'email', 'phone', 'url']) {
    assert.equal(asset.properties[field].type, 'null');
  }
  assert.deepEqual(items.responses[200].content['application/json'].examples.catalog.value.data, [detail.example]);
  for (const {path, method, security, responses} of operations(context)) {
    assert.equal(method, 'get', path);
    assert.deepEqual(security, [{HTTPBearer: []}], path);
    assert.ok(responses[400] && responses[403] && responses[503]);
    assert.ok(!responses[422]);
  }
});

test('la lectura de observaciones distingue filtros temporales, sincronización y antigüedad', () => {
  const operation = context.paths['/api/v1/weather/observations'].get;
  assert.deepEqual(operation.parameters.map(p => p.name).sort(), ['cursor', 'from', 'pageSize', 'stationId', 'to']);
  const page = resolve(context, operation.responses[200].content['application/json'].schema);
  assert.deepEqual(page.required, ['data', 'pagination', 'fallback', 'syncedAt']);
  const item = resolve(context, page.properties.data.items);
  for (const key of ['observedAt', 'downloadedAt', 'syncedAt']) {
    assert.equal(item.properties[key].format, 'date-time');
  }
  assert.equal(item.properties.stale.type, 'boolean');
});

test('MIT, Swagger público y selección compartida del panel', () => {
  for (const api of contracts) assert.equal(api.info.license.name, 'MIT');
  const bundledAudit = YAML.parse(file('docs/api/audit-service/bundle.yaml'));
  assert.deepEqual(Object.keys(bundledAudit.paths), Object.keys(audit.paths));
  assert.doesNotMatch(JSON.stringify(bundledAudit), /"\$ref":"(?!#)/);
  for (const api of [domain, bundledAudit, context]) {
    for (const op of operations(api)) {
      assert.notEqual(op['x-implementation'], 'future');
      assert.doesNotMatch(op.path, /internal|health|actuator|metrics|ingest|zones|hotspots/);
    }
  }
  for (const path of ['/analytics/statistics', '/analytics/incidents', '/map/incidents']) {
    const op = domain.paths[path].get;
    const names = op.parameters.map(p => resolve(domain, p).name);
    for (const key of ['status', 'categoryId', 'departmentId', 'priority', 'from', 'to']) {
      assert.equal(names.filter(n => n === key).length, 1, path + ' ' + key);
    }
    assert.ok(!names.includes('districtId'));
    assert.equal(names.includes('scope'), path.startsWith('/map'));
  }
  const ajv = new Ajv({strict: false});
  addFormats(ajv);
  const schema = domain.components.schemas.StatisticsDTO;
  const validate = ajv.compile({components: domain.components, ...schema});
  assert.ok(validate(schema.example), JSON.stringify(validate.errors));
});
