import {readFileSync, writeFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';

// Comparte el serializador fijado para los contratos HTTP.
const YAML = createRequire(new URL('../openapi/package.json', import.meta.url))('yaml');
const root = new URL('../../', import.meta.url);
const version = process.argv.includes('--v2') ? 2 : 1;
const java = readFileSync(new URL('audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/' + (version === 2 ? 'EventRulesV2.java' : 'EventContract.java'), root), 'utf8');
const uuid = {type:'string', pattern:'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$', format:'uuid'};
const nullableUuid = {anyOf:[uuid,{type:'null'}]};
const rules = [...java.matchAll(/Map.entry\("([A-Z_]+)", rule\("([^"]+)", "([^"]*)", "([^"]*)"\)\)/g)];
if (rules.length !== (version === 2 ? 37 : 24)) throw new Error('Review schema generator after catalog change.');
// Expresiones Unicode de JSON Schema 2020-12. Una pareja válida se evalúa como un único punto.
const textPattern = '^[^\\u0000\\uD800-\\uDFFF]*$';
const detail = name => {
  if (name.endsWith('Id') && name !== 'assetId') return uuid;
  if (['version','assetId'].includes(name)) return {type:'string',pattern:'^[0-9]{1,19}$'};
  const enums = {
    ...(version === 2 ? {outcome:['REASSIGNED','WITHDRAWN','RESOLVED'],visibility:['INTERNAL','PUBLIC'],active:['true','false'],previousActive:['true','false'],nameChanged:['true'],codeChanged:['true'],descriptionChanged:['true']} : {}),
    priority:['LOW','MEDIUM','HIGH','CRITICAL'], previousPriority:['LOW','MEDIUM','HIGH','CRITICAL'],
    decision:['VALIDATE','REJECT','REQUEST_INFORMATION'], status:['REPORTED','AWAITING_INFORMATION','VALIDATED','REJECTED'],
    fromStatus:['PENDING','ASSIGNED_TO_DEPARTMENT','WORK_ASSIGNED','IN_PROGRESS','RESOLVED','CLOSED'],
    toStatus:['PENDING','ASSIGNED_TO_DEPARTMENT','WORK_ASSIGNED','IN_PROGRESS','RESOLVED','CLOSED'],
    role:['CITIZEN','OPERATOR','ADMIN','AUDITOR','TECHNICIAN','DEPARTMENT_COORDINATOR'], scope:['GLOBAL','DEPARTMENT']
  };
  return enums[name] ? {type:'string',enum:enums[name]} : {type:'string',minLength:1,maxLength:2000,pattern:textPattern,not:{pattern:'^\\s*$'}};
};
const schema = {
  $schema:'https://json-schema.org/draft/2020-12/schema',
  $id:'urn:urbanpulse:audit:event:1', title:'UrbanPulse AuditMessage v1', type:'object', additionalProperties:false,
  description:'Las igualdades entre referencias, reglas condicionales de revisión/roles y límite de 32768 bytes se completan en docs/events/README.md y EventContract. Precisión máxima: microsegundos UTC.',
  required:['id','schemaVersion','source','action','resourceType','resourceId','occurredAt','details'],
  properties:{
    id:{...uuid,pattern:'^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'},
    schemaVersion:{type:'integer',const:1}, source:{const:'urbanpulse-backend'},
    action:{type:'string',enum:rules.map(r=>r[1])},resourceType:{type:'string',maxLength:80},resourceId:uuid,
    actorUserId:nullableUuid, reportId:nullableUuid,incidentId:nullableUuid,
    occurredAt:{type:'string',format:'date-time',pattern:'^(?!0000)\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z$'},
    requestId:{type:['string','null'],minLength:1,maxLength:128,pattern:textPattern},summary:{type:['string','null'],minLength:1,maxLength:500,pattern:textPattern},
    details:{type:'object',additionalProperties:{type:'string'}}
  },
  allOf:rules.map(([, action, resource, required, optional])=>{
    const requiredKeys = required.split(' ').filter(Boolean);
    const keys = [...requiredKeys,...optional.split(' ').filter(Boolean)];
    const properties = {resourceType:{const:resource},details:{type:'object',additionalProperties:false,required:requiredKeys,properties:Object.fromEntries(keys.map(k=>[k,detail(k)]))}};
    const topRequired = [];
    if (['REPORT','ATTACHMENT'].includes(resource)) { properties.reportId=uuid; properties.incidentId=uuid; topRequired.push('reportId','incidentId'); }
    if (['INCIDENT','TECHNICAL_EVIDENCE'].includes(resource)) { properties.incidentId=uuid; properties.reportId={type:'null'}; topRequired.push('incidentId'); }
    if (['USER','StaffInvitation','DEPARTMENT_MEMBERSHIP'].includes(resource)) {properties.reportId={type:'null'};properties.incidentId={type:'null'};}
    return {if:{properties:{action:{const:action}},required:['action']},then:{properties,required:topRequired}};
  })
};
if (version === 2) {
  schema.$id='urn:urbanpulse:audit:event:2'; schema.title='UrbanPulse AuditMessage v2';
  schema.properties.schemaVersion.const=2;
  schema.required.push('requestId');schema.properties.requestId=uuid;schema.properties.summary={type:'null'};
  for (const constraint of schema.allOf) {
    const resource=constraint.then.properties.resourceType.const;
    const action = constraint.if.properties.action.const;
    const details = constraint.then.properties.details;
    if (action === 'WORK_ASSIGNED') {
      details.oneOf = [{required:['technicianMembershipId']}, {required:['teamId']}];
    }
    if (action === 'INCIDENT_STATUS_CHANGED') {
      const pairs = [...java.matchAll(/"([A-Z_]+)", Set\.of\(([^)]+)\)/g)];
      if (pairs.length !== 5) throw new Error('Revisar el catálogo de transiciones de v2.');
      details.oneOf = pairs.map(([,from,targets]) => ({
        properties:{fromStatus:{const:from},toStatus:{enum:JSON.parse('[' + targets + ']')}},
        ...(['PENDING','RESOLVED'].includes(from) ? {not:{required:['assignmentId']}} : {}),
      }));
    }
    if (['ASSIGNMENT','COMMENT'].includes(resource)) {
      constraint.then.properties.incidentId=uuid;constraint.then.properties.reportId={type:'null'};
      constraint.then.required.push('incidentId');
    }
    if (['TEAM','TEAM_MEMBERSHIP','DEPARTMENT','CATEGORY'].includes(resource)) {
      constraint.then.properties.incidentId={type:'null'};constraint.then.properties.reportId={type:'null'};
    }
  }
}
const path = fileURLToPath(new URL(`docs/events/event-v${version}.schema.yaml`,root));
// Expande los objetos reutilizados para que cada regla sea legible sin anclas YAML.
const content = YAML.stringify(JSON.parse(JSON.stringify(schema)), {lineWidth: 0});
if (process.argv.includes('--check')) {
  if (readFileSync(path,'utf8') !== content) throw new Error('event-v' + version + '.schema.yaml está desactualizado.');
} else writeFileSync(path,content);
