import {readFileSync, writeFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
const root = new URL('../', import.meta.url);
const version = process.argv.includes('--v2') ? 2 : 1;
const java = readFileSync(new URL('src/main/java/es/grupo18/urbanpulse/audit/messaging/' + (version === 2 ? 'EventRulesV2.java' : 'EventContract.java'), root), 'utf8');
const uuid = {type:'string', pattern:'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$', format:'uuid'};
const nullableUuid = {anyOf:[uuid,{type:'null'}]};
const rules = [...java.matchAll(/Map.entry\("([A-Z_]+)", rule\("([^"]+)", "([^"]*)", "([^"]*)"\)\)/g)];
if (rules.length !== (version === 2 ? 37 : 24)) throw new Error('Review schema generator after catalog change.');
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
  return enums[name] ? {type:'string',enum:enums[name]} : {type:'string',minLength:1,maxLength:2000,pattern:'\\S'};
};
const schema = {
  $schema:'https://json-schema.org/draft/2020-12/schema',
  $id:'urn:urbanpulse:audit:event:1', title:'UrbanPulse AuditMessage v1', type:'object', additionalProperties:false,
  description:'Las igualdades entre referencias, reglas condicionales de revisión/roles y límite de 32768 bytes se completan en event-contract.md y EventContract. Precisión máxima: microsegundos UTC.',
  required:['id','schemaVersion','source','action','resourceType','resourceId','occurredAt','details'],
  properties:{
    id:{...uuid,pattern:'^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'},
    schemaVersion:{type:'integer',const:1}, source:{const:'urbanpulse-backend'},
    action:{type:'string',enum:rules.map(r=>r[1])},resourceType:{type:'string',maxLength:80},resourceId:uuid,
    actorUserId:nullableUuid, reportId:nullableUuid,incidentId:nullableUuid,
    occurredAt:{type:'string',format:'date-time',pattern:'^(?!0000)\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z$'},
    requestId:{type:['string','null'],minLength:1,maxLength:128},summary:{type:['string','null'],minLength:1,maxLength:500},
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
    if (['ASSIGNMENT','COMMENT'].includes(resource)) {
      constraint.then.properties.incidentId=uuid;constraint.then.properties.reportId={type:'null'};
      constraint.then.required.push('incidentId');
    }
    if (['TEAM','TEAM_MEMBERSHIP','DEPARTMENT','CATEGORY'].includes(resource)) {
      constraint.then.properties.incidentId={type:'null'};constraint.then.properties.reportId={type:'null'};
    }
  }
}
const path = fileURLToPath(new URL(`docs/event-v${version}.schema.json`,root));
const content = JSON.stringify(schema,null,2)+'\n';
if (process.argv.includes('--check')) {
  if (readFileSync(path,'utf8') !== content) throw new Error('event-v1.schema.json está desactualizado.');
} else writeFileSync(path,content);
