import { API_URL, AUDIT_API_URL, CONTEXT_API_URL } from "../config/api";

export type Query = Record<string, string | number | boolean | undefined>;
export type Service = "business" | "audit" | "context";
export interface ApiResponse<T> {
  data: T;
  status: number;
  headers: Headers;
  etag: string | null;
  location: string | null;
  retryAfter: string | null;
}
export interface RequestOptions {
  service?: Service;
  method?: "GET" | "POST" | "PATCH" | "PUT" | "DELETE";
  body?: unknown;
  query?: Query;
  etag?: string;
  signal?: AbortSignal;
  responseType?: "json" | "blob";
}
export type Api = <T>(path: string, options?: RequestOptions) => Promise<ApiResponse<T>>;
const messages: Record<number, string> = {
  0: "No hay conexión con el servicio. Comprueba la red.",
  400: "Revisa los datos o vuelve al inicio de la lista.",
  401: "Tu sesión ha caducado. Vuelve a iniciar sesión.",
  403: "Tu cuenta no tiene permiso para esta operación.",
  404: "El recurso no existe o ya no está disponible para tu cuenta.",
  409: "El estado actual no permite la operación. Actualiza los datos antes de continuar.",
  410: "La cuenta pendiente ha caducado. Regístrate de nuevo.",
  412: "El reporte ha cambiado desde que lo abriste. Revisa los cambios antes de corregirlo.",
  413: "El envío supera el tamaño permitido. Reduce el contenido.",
  415: "El formato del archivo no es compatible.",
  422: "Revisa los datos y vuelve a intentarlo.",
  428: "Falta la versión del reporte. Actualiza el detalle para recuperarla.",
  429: "Se han realizado demasiadas solicitudes.",
  500: "El servicio no ha podido completar la solicitud.",
  503: "El servicio no está disponible ahora. Prueba más tarde.",
};
const reasons: Record<string, string> = {
  EMAIL_CONFLICT: "Este correo ya está registrado. Inicia sesión con tu cuenta.",
  INVALID_VERIFICATION_CODE: "El código no es válido o ha caducado. Revísalo o solicita otro.",
  INVALID_INVITATION_CODE: "Este código no es válido para tu cuenta o ha caducado.",
  PERMISSION_ALREADY_GRANTED: "La cuenta ya tiene este permiso.",
  INVITATION_NOT_ACTIVE: "La invitación ya no está activa.",
  LAST_ACTIVE_ADMIN: "Debe quedar al menos un administrador activo y verificado.",
  CATEGORY_DUPLICATE: "Ya existe una categoría con ese nombre, quizá inactiva.",
  DEPARTMENT_DUPLICATE: "El nombre o código ya está en uso.",
  DEPARTMENT_HAS_OPEN_INCIDENTS:
    "El departamento conserva incidencias abiertas. Trasládalas o ciérralas antes de desactivarlo.",
  WORK_ALREADY_DISTRIBUTED: "Ya se ha asignado trabajo. No se puede cambiar de departamento o prioridad.",
  PROCESSING_VERSION_MISMATCH: "El expediente ha cambiado. Consulta la versión actual y revisa la decisión.",
  ASSIGNMENT_MISMATCH: "La asignación ha cambiado. Comprueba quién tiene ahora el trabajo.",
  ALREADY_ACCEPTED: "El trabajo ya está aceptado. Actualiza la incidencia.",
  ALREADY_ASSIGNED: "Elige un destino distinto del actual.",
  PENDING_REPORTS: "Quedan reportes pendientes de revisión. Completa la revisión antes del cierre.",
  INVALID_TARGET: "El destino ya no es elegible. Actualiza los datos y elige otro.",
  ACTIVE_ASSIGNMENT:
    "Hay trabajo activo que quedaría sin personal elegible. Asegura un relevo antes de continuar.",
  TEAM_VERSION_CONFLICT: "El equipo ha cambiado. Consulta la versión actual antes de guardar.",
  TEAM_MEMBERSHIP_DUPLICATE: "Esta persona ya forma parte del equipo.",
  ATTACHMENT_LIMIT_REACHED: "Ya hay cinco fotografías activas. Actualiza la lista.",
  ATTACHMENTS_FROZEN: "La revisión impide modificar las fotografías de este reporte.",
  WORK_EVIDENCE_FROZEN: "El trabajo no admite cambios en las fotografías.",
  INVALID_ATTACHMENT_FORMAT: "Selecciona una fotografía JPEG o PNG válida.",
  ATTACHMENT_TOO_LARGE: "La fotografía supera los 10 MiB.",
  MAP_RESULT_LIMIT: "Hay demasiados puntos. Acerca el mapa o limita la consulta con los filtros.",
  MAP_QUERY_TIMEOUT: "La zona tardó demasiado en responder. Prueba con una extensión menor.",
  AUTHORIZATION_CHANGED: "Ha cambiado el acceso. Vuelve a consultar los datos.",
  INVALID_RESPONSE: "La respuesta está incompleta. Vuelve a consultar el recurso.",
};
const fieldLabels: Record<string, string> = {
  email: "correo electrónico",
  password: "contraseña",
  currentPassword: "contraseña actual",
  newPassword: "nueva contraseña",
  displayName: "nombre visible",
  title: "título",
  description: "descripción",
  code: "código",
  name: "nombre",
  categoryId: "categoría",
  reason: "motivo",
  justification: "justificación",
  message: "mensaje",
  resolutionNotes: "notas de resolución",
  coordinates: "ubicación",
  latitude: "latitud",
  longitude: "longitud",
  accuracyMeters: "precisión",
  role: "permiso",
  userId: "persona",
  departmentId: "departamento",
  teamId: "equipo",
  priority: "prioridad",
  status: "estado",
  visibility: "visibilidad",
  file: "fotografía",
};
function validationMessage(errors: unknown) {
  if (!Array.isArray(errors)) return undefined;
  const labels = new Set<string>();
  for (const error of errors) {
    if (typeof error?.field !== "string") continue;
    const field = error.field.split(".").at(-1);
    if (typeof field === "string" && Object.hasOwn(fieldLabels, field)) labels.add(fieldLabels[field]);
  }
  return labels.size ? "Revisa " + [...labels].join(", ") + "." : undefined;
}
export function retryTime(header: string | null, now = Date.now()) {
  if (!header) return 0;
  const time = /^\d+$/.test(header) ? now + Number(header) * 1000 : Date.parse(header);
  return Number.isSafeInteger(time) && time > now ? time : 0;
}
export class ApiError extends Error {
  readonly retryAt: number;
  constructor(
    public status: number,
    public code: string,
    detail?: string,
    public retryAfter: string | null = null,
    public requestId?: string,
    public uncertain = false
  ) {
    const message =
      status === 404
        ? messages[404]
        : ((Object.hasOwn(reasons, code) ? reasons[code] : undefined) ??
          (detail && [409, 422].includes(status) ? detail : messages[status]) ??
          "No se pudo completar la petición.");
    super(
      uncertain
        ? message + " El resultado es incierto. Comprueba los datos antes de volver a enviar."
        : message
    );
    this.retryAt = retryTime(retryAfter);
  }
  get temporary() {
    return this.status === 0 || this.status === 429 || this.status >= 500;
  }
  get denied() {
    return [401, 403, 404].includes(this.status);
  }
  get conflict() {
    return [409, 412, 428].includes(this.status);
  }
}
export function strongTag(tag: string | null): tag is string {
  return !!tag && /^"[\x21\x23-\x7e\x80-\xff]*"$/.test(tag);
}
export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : "No se pudo completar la operación.";
}
export async function request<T>(
  path: string,
  options: RequestOptions = {},
  token?: string
): Promise<ApiResponse<T>> {
  const { service = "business", method = "GET", signal, body, etag } = options;
  const write = method !== "GET";
  if (service !== "business" && (write || body !== undefined))
    throw new Error("Este servicio solo permite consultas.");
  if (!/^\/[a-zA-Z0-9-]+(?:\/[a-zA-Z0-9-]+)*$/.test(path)) throw new Error("Ruta de recurso no válida.");
  const origins = { business: API_URL, audit: AUDIT_API_URL, context: CONTEXT_API_URL };
  const url = new URL(origins[service] + path);
  for (const [name, value] of Object.entries(options.query ?? {})) {
    if (value !== undefined && value !== "") url.searchParams.set(name, String(value));
  }
  const image = options.responseType === "blob";
  const headers = new Headers({
    Accept: (image ? "image/jpeg, image/png" : "application/json") + ", application/problem+json",
  });
  if (token && path !== "/auth/login" && path !== "/auth/register")
    headers.set("Authorization", "Bearer " + token);
  const multipart = typeof FormData !== "undefined" && body instanceof FormData;
  if (body !== undefined && !multipart) headers.set("Content-Type", "application/json");
  if (etag !== undefined) {
    if (!strongTag(etag)) throw new ApiError(428, "IF_MATCH_REQUIRED");
    headers.set(write ? "If-Match" : "If-None-Match", etag);
  }
  const controller = new AbortController();
  const cancel = () => controller.abort();
  if (signal?.aborted) cancel();
  signal?.addEventListener("abort", cancel, { once: true });
  const timer = setTimeout(cancel, multipart || image ? 90000 : 30000);
  try {
    const response = await fetch(url, {
      method,
      headers,
      body: body === undefined ? undefined : multipart ? body : JSON.stringify(body),
      signal: controller.signal,
      cache: "no-store",
      credentials: "omit",
      redirect: "error",
    });
    const { status, headers: h } = response;
    const meta = {
      status,
      headers: h,
      etag: h.get("ETag"),
      location: h.get("Location"),
      retryAfter: h.get("Retry-After"),
    };
    // Una respuesta condicional nunca es un JSON vacío que sustituya a la representación.
    if (status === 304 || status === 204) {
      if ((status === 304 && (!etag || write)) || (status === 204 && !write))
        throw new ApiError(status, "INVALID_RESPONSE", undefined, null, undefined, write);
      return { ...meta, data: undefined as T };
    }
    if (response.ok && image) {
      const blob = await response.blob();
      if (!/^image\/(png|jpeg)$/i.test(blob.type.split(";")[0]))
        throw new ApiError(status, "INVALID_RESPONSE");
      return { ...meta, data: blob as T };
    }
    const raw = await response.text();
    let data: unknown;
    if (raw) {
      try {
        data = JSON.parse(raw);
      } catch {
        /* Un proxy puede devolver texto en lugar de ProblemDetail. */
      }
    }
    if (!response.ok) {
      const problem = data as Record<string, unknown> | null;
      const code = typeof problem?.code === "string" ? problem.code : "HTTP_ERROR";
      const reference =
        typeof problem?.requestId === "string" && /^[a-f0-9-]{36}$/i.test(problem.requestId)
          ? problem.requestId
          : undefined;
      const invalid = status === 422 ? validationMessage(problem?.errors) : undefined;
      const detail =
        invalid ??
        (typeof problem?.detail === "string" && (status === 409 || status === 422)
          ? problem.detail
          : undefined);
      throw new ApiError(status, code, detail, meta.retryAfter, reference, write && status >= 500);
    }
    if (!(status === 202 && !raw) && (data === null || typeof data !== "object"))
      throw new ApiError(status, "INVALID_RESPONSE", undefined, null, undefined, write);
    return { ...meta, data: data as T };
  } catch (error) {
    if (error instanceof ApiError || signal?.aborted) throw error;
    throw new ApiError(0, "CONNECTION_ERROR", undefined, null, undefined, write);
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener("abort", cancel);
  }
}
