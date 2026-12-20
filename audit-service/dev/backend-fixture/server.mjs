/** Doble HTTP de desarrollo: tokens opacos fixture-*, nunca autenticación real. */
import http from 'node:http';
import { timingSafeEqual } from 'node:crypto';
const key = process.env.AUDIT_SERVICE_KEY;
if (!key || key.length < 32) throw new Error('Clave técnica de fixture requerida');
const id = n => `019b0000-0000-7000-8000-${String(n).padStart(12, '0')}`;
const initial = () => ({ admin: true, auditor: true, coordinator: true, incidentId: id(20), status: 'VALIDATED', version: 0, mode: 'normal' });
let state = initial();
const users = { citizen: 1, admin: 2, auditor: 3, operator: 4, coordinator: 5, other: 6, technician: 7 };
const server = http.createServer(async (req, res) => {
  const send = (code, body) => { res.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' }); res.end(body === undefined ? undefined : JSON.stringify(body)); };
  const supplied = Buffer.from(req.headers['x-urbanpulse-service-key'] ?? '');
  if (supplied.length !== Buffer.byteLength(key) || !timingSafeEqual(supplied, Buffer.from(key))) return send(403, { code: 'SERVICE_FORBIDDEN' });
  // Control acotado del doble: misma clave técnica, puerto publicado solo en loopback.
  if (req.method === 'POST' && req.url === '/_fixture/reset') { state = initial(); return send(204); }
  if (req.method === 'POST' && req.url === '/_fixture/state') {
    let data = ''; for await (const chunk of req) { data += chunk; if (data.length > 4096) return send(413, {}); }
    try { const change = JSON.parse(data); if (Object.keys(change).some(k => !(k in state))) return send(400, {}); state = { ...state, ...change }; return send(204); }
    catch { return send(400, {}); }
  }
  if (req.method !== 'GET') return send(405, {});
  if (state.mode === 'unavailable') return send(503, { code: 'SERVICE_UNAVAILABLE' });
  if (state.mode === 'timeout') await new Promise(resolve => setTimeout(resolve, 6000));
  if (req.url === '/internal/v1/audit-access/health') return send(204);
  const name = req.headers.authorization?.replace(/^Bearer fixture-/, '');
  if (name === 'unverified') return send(403, { code: 'EMAIL_NOT_VERIFIED' });
  if (!users[name] || state.mode === 'revoked') return send(401, { code: 'UNAUTHORIZED' });
  if (state.mode === 'malformed') return send(200, { contractVersion: 1 });
  const user = users[name], context = { contractVersion: 1, userId: id(user), auditRead: (name === 'admin' && state.admin) || (name === 'auditor' && state.auditor), securityRevision: `fixture-${state.admin}-${state.auditor}`, history: null };
  if (req.url === '/internal/v1/audit-access/me') return send(200, context);
  if (req.url !== `/internal/v1/audit-access/reports/${id(30)}/history-context`) return send(404, { code: 'REPORT_NOT_FOUND' });
  const allowed = ['citizen', 'admin', 'operator'].includes(name) || (name === 'coordinator' && state.coordinator && state.status === 'VALIDATED');
  if (!allowed) return send(404, { code: 'REPORT_NOT_FOUND' });
  const identify = name !== 'coordinator';
  context.history = { reportId: id(30), incidentId: state.incidentId, associatedAt: '2026-11-30T10:00:00Z', status: state.status,
    includeIncidentEvents: state.status === 'VALIDATED', identifyReporter: identify,
    visibleReporter: identify ? { id: id(1), displayName: 'Titular sintético' } : null,
    reportVersion: state.version, incidentVersion: 0, departmentNames: { [id(10)]: 'Vías públicas' } };
  send(200, context);
}).listen(8082, '0.0.0.0', () => console.log('Doble HTTP de desarrollo en 8082; no es un proveedor de identidad.'));

// Node es PID 1 en este contenedor. Completar las solicitudes abiertas antes de salir.
process.once('SIGTERM', () => server.close());
