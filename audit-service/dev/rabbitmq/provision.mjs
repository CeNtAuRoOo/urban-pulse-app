// Solo aprovisionamiento local: las credenciales se obtienen del entorno.
const base = process.env.RABBITMQ_MANAGEMENT_URL ?? 'http://rabbitmq:15672';
const auth = 'Basic ' + Buffer.from(`${process.env.RABBITMQ_ADMIN_USER}:${process.env.RABBITMQ_ADMIN_PASSWORD}`).toString('base64');
const vhost = encodeURIComponent(process.env.RABBITMQ_VHOST ?? 'urbanpulse');
// check_running puede preceder unos instantes a la disponibilidad del plugin HTTP.
for (let attempt = 0; ; attempt++) {
  try {
    const response = await fetch(`${base}/api/overview`, {headers: {authorization: auth}, signal: AbortSignal.timeout(3000)});
    if (response.ok) break;
    if (response.status === 401 || response.status === 403) throw new Error('Invalid provisioning credentials');
  } catch (error) {
    if (error.message === 'Invalid provisioning credentials') throw error;
  }
  if (attempt === 29) throw new Error('RabbitMQ Management unavailable');
  await new Promise(resolve => setTimeout(resolve, 1000));
}
async function put(path, body) {
  const response = await fetch(`${base}/api/${path}`, {method: 'PUT', headers: {authorization: auth, 'content-type': 'application/json'}, body: JSON.stringify(body)});
  if (!response.ok) throw new Error(`Provisioning failed: ${response.status}`);
}
await put(`vhosts/${vhost}`, {});
for (const name of ['urbanpulse.audit', 'urbanpulse.audit.dlx']) {
  await put(`exchanges/${vhost}/${name}`, {type: 'direct', durable: true, auto_delete: false, internal: false, arguments: {}});
}
// Solo la cuarentena conserva entregas repetidas sin límite. La política no requiere recrear la cola.
await put('policies/' + vhost + '/audit-quarantine', {
  pattern: '^urbanpulse\\.audit\\.dlq$', 'apply-to': 'quorum_queues', priority: 10,
  definition: {'delivery-limit': -1},
});
for (const name of ['urbanpulse.audit.v1', 'urbanpulse.audit.v2', 'urbanpulse.audit.dlq']) {
  await put(`queues/${vhost}/${name}`, {durable: true, auto_delete: false, arguments: {'x-queue-type': 'quorum'}});
}
await put(`policies/${vhost}/audit-dead-letter`, {pattern: '^urbanpulse\\.audit\\.v[12]$', 'apply-to': 'quorum_queues', priority: 10,
  definition: {'dead-letter-exchange': 'urbanpulse.audit.dlx', 'dead-letter-routing-key': 'audit.failed',
    'dead-letter-strategy': 'at-least-once', overflow: 'reject-publish', 'delivery-limit': 20}});
for (const [exchange, queue, key] of [['urbanpulse.audit', 'urbanpulse.audit.v1', 'audit.v1'], ['urbanpulse.audit','urbanpulse.audit.v2','audit.v2'], ['urbanpulse.audit.dlx', 'urbanpulse.audit.dlq', 'audit.failed']]) {
  const response = await fetch(`${base}/api/bindings/${vhost}/e/${exchange}/q/${queue}`, {method: 'POST', headers: {authorization: auth, 'content-type': 'application/json'}, body: JSON.stringify({routing_key: key, arguments: {}})});
  if (!response.ok) throw new Error(`Binding failed: ${response.status}`);
}
for (const kind of ['PRODUCER', 'CONSUMER']) {
  const user = process.env[`RABBITMQ_${kind}_USER`];
  if (!user || !process.env[`RABBITMQ_${kind}_PASSWORD`]) throw new Error('Missing credentials');
  await put(`users/${encodeURIComponent(user)}`, {password: process.env[`RABBITMQ_${kind}_PASSWORD`], tags: ''});
  await put(`permissions/${vhost}/${encodeURIComponent(user)}`, {configure: '^$', write: kind === 'PRODUCER' ? '^urbanpulse\\.audit$' : '^$', read: kind === 'CONSUMER' ? '^urbanpulse\\.audit\\.v[12]$' : '^$'});
}
console.log('Audit topology and restricted technical users provisioned.');
