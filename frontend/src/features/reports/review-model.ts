import type {
  Candidate,
  Decision,
  Incident,
  ReassociationRequest,
  Report,
  ReviewRequest,
} from "@/types/operations";
import { selected, textLength } from "@/services/validation";

export function reviewRequest(
  report: Report,
  decision: Decision,
  reason: string,
  categoryId: string
): ReviewRequest {
  const expectedReportVersion = report.version;
  if (report.status !== "REPORTED" && !(report.status === "AWAITING_INFORMATION" && decision === "REJECT"))
    throw new Error("Este reporte ya no admite esa revisión.");
  if (decision !== "VALIDATE")
    return { expectedReportVersion, decision, reason: textLength(reason, 3, 2000, "Motivo") };
  if (report.validatedReportCount === undefined)
    throw new Error("Actualiza el detalle para comprobar la clasificación.");
  if (report.validatedReportCount > 0) return { decision, expectedReportVersion };
  if (report.incidentVersion === undefined) throw new Error("Falta la versión de la incidencia.");
  return {
    expectedReportVersion,
    decision,
    expectedIncidentVersion: report.incidentVersion,
    categoryId: selected(categoryId, "una categoría activa"),
  };
}
export function canMove(report: Report, source?: Incident) {
  return (
    !!source &&
    report.status !== "REJECTED" &&
    source.incidentId === report.incidentId &&
    source.status === "PENDING" &&
    source.reportCount === 1
  );
}
export function needsCategory(report: Report, target: Incident) {
  return (
    report.status === "VALIDATED" &&
    target.status === "PENDING" &&
    target.validatedReportCount === 0 &&
    !target.category?.active
  );
}
export function reassociation(
  report: Report,
  source: Incident,
  target: Incident,
  categoryId: string
): ReassociationRequest {
  if (!canMove(report, source) || source.version !== report.incidentVersion)
    throw new Error("Actualiza la incidencia de origen antes de continuar.");
  if (target.incidentId === source.incidentId || ["RESOLVED", "CLOSED"].includes(target.status))
    throw new Error("Selecciona otra incidencia abierta.");
  return {
    sourceIncidentId: source.incidentId,
    incidentId: target.incidentId,
    expectedReportVersion: report.version,
    expectedSourceIncidentVersion: source.version,
    expectedTargetIncidentVersion: target.version,
    ...(needsCategory(report, target)
      ? { categoryId: selected(categoryId, "una categoría activa para el destino") }
      : {}),
  };
}
export const reasons: Record<Candidate["reasons"][number], string> = {
  NEARBY_LOCATION: "Cercanía",
  CLOSE_IN_TIME: "Fechas próximas",
  SAME_CATEGORY: "Misma categoría",
  REPORT_SUPPORT: "Otros reportes",
};
