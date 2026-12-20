import { isUuid, reportStates } from "./contracts.js";
export { isUuid };

export function number(name, fallback, min, max, integer = true) {
  if (__ENV[name] !== undefined && !__ENV[name].trim()) throw new Error(`${name}: no puede estar vacío.`);
  const value = __ENV[name] === undefined ? fallback : Number(__ENV[name]);
  if (!Number.isFinite(value) || value < min || value > max || (integer && !Number.isInteger(value))) {
    throw new Error(`${name}: valor fuera de ${min}..${max}`);
  }
  return value;
}

export function choice(name, fallback, values) {
  const value = __ENV[name] === undefined ? fallback : __ENV[name];
  if (!value.trim()) throw new Error(`${name}: no puede estar vacío.`);
  if (!values.includes(value)) throw new Error(`${name}: usar ${values.join(", ")}`);
  return value;
}

export function requireFlag(name) {
  if (__ENV[name] !== "1") throw new Error(`Se requiere ${name}=1 en un entorno de pruebas autorizado.`);
}

export function uuid(name, required = true) {
  const value = __ENV[name];
  if (value === undefined && !required) return undefined;
  if (!isUuid(value)) throw new Error(`${name}: se requiere el UUID real del fixture de pruebas.`);
  return value.toLowerCase();
}

// El lanzador acaba de cotejar ambos destinos con el mismo proyecto y sus tres volúmenes.
if (__ENV.K6_ENVIRONMENT !== "isolated-test" || !/^up-audit-check-[0-9a-f]{16}$/.test(__ENV.K6_PROJECT || "")) {
  throw new Error("Se requiere el laboratorio desechable de k6/run.mjs.");
}
function origin(name) {
  const match = /^http:\/\/127\.0\.0\.1:([1-9]\d{0,4})$/.exec(__ENV[name] || "");
  if (!match || Number(match[1]) > 65535) throw new Error(name + " debe ser el puerto local del laboratorio.");
  return match[0];
}
export const baseUrl = origin("BASE_URL");
export const auditBaseUrl = origin("AUDIT_BASE_URL");
if (baseUrl === auditBaseUrl) throw new Error("AUDIT_BASE_URL debe corresponder al segundo servicio.");

export const timeoutSeconds = number("HTTP_TIMEOUT_SECONDS", 10, 1, 30);
export const page = number("PAGE", 1, 1, 10000);
export const pageSize = number("PAGE_SIZE", 20, 1, 100);
export const pagination = `page=${page}&pageSize=${pageSize}`;
export const pauseSeconds = number("PAUSE_SECONDS", 1, 0.5, 30, false);

export function query(parameters) {
  return Object.entries(parameters)
    .filter(([, value]) => value !== undefined)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    .join("&");
}

export function staffQuery() {
  const status = choice("REPORT_STATUS", "REPORTED", reportStates);
  return query({ page, pageSize, status });
}

export function mapQuery() {
  const minLat = number("MAP_MIN_LAT", 36, -90, 90, false);
  const minLon = number("MAP_MIN_LON", -6, -180, 180, false);
  const maxLat = number("MAP_MAX_LAT", 38, -90, 90, false);
  const maxLon = number("MAP_MAX_LON", -3, -180, 180, false);
  const zoom = number("MAP_ZOOM", 8, 0, 22);
  const maxSpan = Math.min(360, 1440 / Math.pow(2, zoom));
  if (minLat >= maxLat || minLon >= maxLon || maxLat - minLat > maxSpan || maxLon - minLon > maxSpan) {
    throw new Error("Viewport MAP_* incompatible con WGS84 o con MAP_ZOOM.");
  }
  const expectedId = uuid("MAP_EXPECTED_INCIDENT_ID", false);
  if (expectedId && zoom < 18)
    throw new Error("MAP_EXPECTED_INCIDENT_ID exige zoom >=18 para comprobar un marcador individual.");
  return { search: query({ minLat, minLon, maxLat, maxLon, zoom }), expectedId };
}
