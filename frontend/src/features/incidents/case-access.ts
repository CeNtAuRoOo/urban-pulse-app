import type { Api } from "@/services/http";
import { permissions } from "@/services/permissions";
import type { CursorPage, Identity, Page, TeamMember } from "@/types/api";
import type { Assignment, Incident, ReportSummary, StatusChange } from "@/types/operations";

/** No existe un filtro por incidencia en la bandeja personal. Solo se conserva la respuesta sí/no. */
async function hasInterest(api: Api, id: string, signal: AbortSignal) {
  const seen = new Set<string>();
  let cursor: string | undefined;
  do {
    const response = await api<CursorPage<ReportSummary>>("/reports/mine", {
      signal,
      query: { cursor, pageSize: 100 },
    });
    if (response.data.data.some((report) => report.incidentId === id && report.status !== "REJECTED"))
      return true;
    cursor = response.data.pagination.nextCursor ?? undefined;
    if (cursor && seen.has(cursor))
      throw new Error("No se pudo completar la comprobación de reportes propios.");
    if (cursor) seen.add(cursor);
  } while (cursor);
  return false;
}

export async function inTeam(
  api: Api,
  department: string,
  teamId: string,
  actor: string,
  signal?: AbortSignal
) {
  const path = "/departments/" + department + "/teams/" + teamId + "/members";
  for (let page = 1; ; page++) {
    const { data } = await api<Page<TeamMember>>(path, {
      signal,
      query: { page, pageSize: 100, eligible: true },
    });
    if (data.data.some((member) => member.userId === actor && member.eligible)) return true;
    if (page >= data.pagination.totalPages) return false;
  }
}

export function scopeFor(user: Identity, item: Incident) {
  const access = permissions(user);
  const department = item.assignedDepartment?.id;
  const coordinates = access.coordinates(department);
  return {
    global: access.staff,
    history: access.staff || coordinates,
    supervisor: access.admin || coordinates,
    technician: access.technician(department),
  };
}
export interface Checks {
  interested: boolean;
  executes: boolean;
  distributed: boolean;
  lastResolver?: string;
  pendingReviews?: boolean;
}

export async function checkCase(
  api: Api,
  actor: Identity,
  item: Incident,
  signal: AbortSignal
): Promise<Checks> {
  const scope = scopeFor(actor, item);
  const { status, currentAssignment: job, assignedDepartment: department, incidentId } = item;
  const path = "/incidents/" + incidentId;
  const queue = status === "ASSIGNED_TO_DEPARTMENT",
    resolved = status === "RESOLVED";
  // Si el técnico no tiene otro ámbito, la lectura del expediente ya requiere que sea ejecutor.
  async function execution() {
    if (!job || !department || !scope.technician) return false;
    if (job.departmentMembershipId)
      return permissions(actor).technical.some((m) => m.id === job.departmentMembershipId);
    if (!job.teamId) return false;
    return !scope.history || inTeam(api, department.id, job.teamId, actor.id, signal);
  }
  async function pending() {
    if (!scope.global || !(resolved || status === "PENDING")) return undefined;
    if (item.reportCount === item.validatedReportCount) return false;
    for (const filter of ["REPORTED", "AWAITING_INFORMATION"]) {
      const { data } = await api<Page<ReportSummary>>(path + "/reports", {
        query: { page: 1, pageSize: 1, status: filter },
        signal,
      });
      if (data.data.length) return true;
    }
    return false;
  }
  const [interested, executes, first, latest, pendingReviews] = await Promise.all([
    scope.history && status !== "CLOSED" && item.validatedReportCount > 0
      ? hasInterest(api, incidentId, signal)
      : false,
    execution(),
    queue && scope.history
      ? api<CursorPage<Assignment>>(path + "/assignments", { query: { pageSize: 1 }, signal })
      : undefined,
    resolved && scope.supervisor
      ? api<CursorPage<StatusChange>>(path + "/status-changes", { query: { pageSize: 1 }, signal })
      : undefined,
    pending(),
  ]);
  const change = latest?.data.data[0];
  return {
    interested,
    executes,
    distributed: !!job || !!first?.data.data.length,
    lastResolver: change?.toStatus === "RESOLVED" ? change.changedByUserId : undefined,
    pendingReviews,
  };
}

export const tasks = {
  priority: "Fijar prioridad",
  refer: "Derivar",
  transfer: "Transferir",
  assign: "Asignar trabajo",
  replace: "Sustituir asignación",
  withdraw: "Retirar asignación",
  accept: "Aceptar trabajo",
  start: "Iniciar trabajo",
  resolve: "Resolver incidencia",
  reopen: "Reabrir",
  close: "Cerrar incidencia",
};
export type Task = keyof typeof tasks;

/** Las lecturas orientan la interfaz. Cada escritura vuelve a comprobarse en el servidor. */
export function actionsFor(user: Identity, item: Incident, checks?: Checks) {
  const { supervisor, global, history } = scopeFor(user, item);
  const available: Task[] = [];
  const job = item.currentAssignment;
  const accepted = !!job?.accepted;
  const pending = item.status === "PENDING";
  const queue = item.status === "ASSIGNED_TO_DEPARTMENT";
  const mutable = item.status !== "CLOSED" && item.validatedReportCount > 0;
  const independent = !!checks && !checks.interested && mutable;
  if (checks?.executes && job) {
    if (item.status === "WORK_ASSIGNED") available.push(accepted ? "start" : "accept");
    if (item.status === "IN_PROGRESS" && accepted) available.push("resolve");
  }
  if (independent) {
    if (supervisor && item.assignedDepartment && item.category && item.priority) {
      if (queue && !job) available.push("assign");
      if (job && (item.status === "WORK_ASSIGNED" || item.status === "IN_PROGRESS"))
        available.push("replace", "withdraw");
    }
    if (!checks.distributed) {
      if (global && pending && item.priority && checks.pendingReviews === false) available.push("refer");
      if ((pending && global) || (queue && supervisor)) available.push("priority");
      if (global && queue) available.push("transfer");
    }
    if (supervisor && item.status === "RESOLVED") {
      if (checks.lastResolver && checks.lastResolver !== user.id && !checks.pendingReviews)
        available.push("close");
      available.push("reopen");
    }
  }
  return {
    available,
    publicComment: history && independent,
    upload: !!checks?.executes && accepted,
    moderate: supervisor && independent && accepted,
  };
}
