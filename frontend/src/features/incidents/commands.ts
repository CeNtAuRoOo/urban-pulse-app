import type { AssignmentRequest, ChangeRequest, Comment, Incident, Priority } from "@/types/operations";
import { selected, textLength } from "@/services/validation";
import { priorities } from "@/services/format";
import type { Task } from "./case-access";

export interface Draft {
  priority: string;
  department: string;
  category: string;
  target: "team" | "technician";
  recipient: string;
  notes: string;
}
export function emptyDraft(item: Incident): Draft {
  return {
    priority: "",
    department: "",
    category: item.category?.active ? item.category.id : "",
    target: "technician",
    recipient: "",
    notes: "",
  };
}
export function commentBody(text: string, visibility: Comment["visibility"]) {
  if (/\p{Cc}/u.test(text))
    throw new Error("El comentario debe escribirse en una sola línea, sin caracteres de control.");
  return { body: textLength(text, 1, 4000, "Comentario"), visibility };
}
export function command(item: Incident, task: Task, draft: Draft) {
  const expectedIncidentVersion = item.version;
  const incident = "/incidents/" + item.incidentId;
  const current = item.currentAssignment?.id;
  const post = <T>(suffix: string, body: T) => ({ path: incident + suffix, method: "POST" as const, body });
  const change = (body: ChangeRequest) => post("/status-changes", body);
  const reason = (max = 2000) => textLength(draft.notes, 3, max, "Motivo");
  switch (task) {
    case "priority": {
      if (!Object.hasOwn(priorities, draft.priority) || draft.priority === item.priority)
        throw new Error("Elige un nivel de prioridad diferente al actual.");
      return post("/priority-decisions", {
        expectedIncidentVersion,
        priority: draft.priority as Priority,
        justification: textLength(draft.notes, 3, 2000, "Justificación"),
      });
    }
    case "refer":
    case "transfer": {
      const departmentId = selected(draft.department, "el departamento de destino");
      if (departmentId === item.assignedDepartment?.id)
        throw new Error("Elige un departamento diferente al actual.");
      const category =
        task === "refer" ? { categoryId: selected(draft.category, "una categoría activa") } : {};
      return {
        path: incident + "/department",
        method: "PUT" as const,
        body: { expectedIncidentVersion, departmentId, reason: reason(), ...category },
      };
    }
    case "assign":
    case "replace": {
      if ((task === "replace") !== !!current)
        throw new Error("La asignación ha cambiado. Actualiza la incidencia.");
      const base = {
        expectedIncidentVersion,
        reason: reason(1000),
        ...(current ? { expectedAssignmentId: current } : {}),
      };
      const body: AssignmentRequest =
        draft.target === "team"
          ? { ...base, teamId: selected(draft.recipient, "un equipo") }
          : { ...base, technicianId: selected(draft.recipient, "una persona") };
      return post("/assignments", body);
    }
    case "close":
    case "reopen":
      return change({
        expectedIncidentVersion,
        toStatus: task === "close" ? "CLOSED" : "ASSIGNED_TO_DEPARTMENT",
        reason: reason(),
      });
    default:
      if (!current) throw new Error("Ya no hay trabajo activo. Actualiza la incidencia.");
      switch (task) {
        case "accept":
          return post("/assignments/" + current + "/acceptance", { expectedIncidentVersion });
        case "withdraw":
          return post("/assignments/" + current + "/termination", {
            expectedIncidentVersion,
            reason: reason(),
          });
        case "start":
          return change({ expectedIncidentVersion, toStatus: "IN_PROGRESS", assignmentId: current });
        case "resolve":
          return change({
            expectedIncidentVersion,
            toStatus: "RESOLVED",
            assignmentId: current,
            resolutionNotes: textLength(draft.notes, 3, 5000, "Notas de resolución"),
          });
      }
  }
}
