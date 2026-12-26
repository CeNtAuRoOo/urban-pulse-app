import type { Role } from "@/types/api";
import type { Decision, IncidentStatus, Priority, ReportStatus } from "@/types/operations";

export const roles: Record<Role, string> = {
  CITIZEN: "Ciudadanía",
  ADMIN: "Administración",
  OPERATOR: "Operación",
  AUDITOR: "Auditoría",
  DEPARTMENT_COORDINATOR: "Coordinación",
  TECHNICIAN: "Personal técnico",
};
export const reportLabels: Record<ReportStatus, string> = {
  REPORTED: "Sin revisar",
  AWAITING_INFORMATION: "Falta información",
  VALIDATED: "Validado",
  REJECTED: "Rechazado",
};
export const statusLabels: Record<IncidentStatus, string> = {
  PENDING: "Pendiente",
  ASSIGNED_TO_DEPARTMENT: "En departamento",
  WORK_ASSIGNED: "Trabajo asignado",
  IN_PROGRESS: "En curso",
  RESOLVED: "Resuelta",
  CLOSED: "Cerrada",
};
export const priorities: Record<Priority, string> = {
  LOW: "Baja",
  MEDIUM: "Media",
  HIGH: "Alta",
  CRITICAL: "Crítica",
};
export const decisions: Record<Decision, string> = {
  VALIDATE: "Validación",
  REJECT: "Rechazo",
  REQUEST_INFORMATION: "Solicitud de información",
};
const date = new Intl.DateTimeFormat("es-ES", { day: "2-digit", month: "short", year: "numeric" });
const time = new Intl.DateTimeFormat("es-ES", { hour: "2-digit", minute: "2-digit" });
export function day(instant: string) {
  return date.format(new Date(instant));
}
export function hour(instant: string) {
  return time.format(new Date(instant));
}
export function when(instant?: string | null) {
  return instant ? day(instant) + " · " + hour(instant) : "—";
}
const auditDate = new Intl.DateTimeFormat("es-ES", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  timeZone: "UTC",
});
/** Misma zona que los filtros, el detalle del evento y el agregado diario. */
export function auditWhen(instant: string) {
  const event = new Date(instant);
  return auditDate.format(event) + " · " + event.toISOString().slice(11, 16) + " UTC";
}
export function shortId(id: string) {
  return id.slice(-8).toUpperCase();
}
export function initials(name: string) {
  return name
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((part) => Array.from(part)[0])
    .join("")
    .toUpperCase();
}
export function flag(value: string) {
  return value === "true" ? true : value === "false" ? false : undefined;
}
