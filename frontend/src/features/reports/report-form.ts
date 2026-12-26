import type { Incident, Report, ReportInput } from "@/types/operations";
import { nonEmptyPatch, selected, textLength } from "@/services/validation";
import { coordinateFields, coordinates } from "../territory/coordinates";

export function reportFields(report?: Report) {
  return {
    title: report?.title ?? "",
    description: report?.description ?? "",
    categoryId: report?.category?.id ?? "",
    position: coordinateFields(report?.location.coordinates),
  };
}
type ReportFields = ReturnType<typeof reportFields>;

export function categoryEditable(report: Report, staff: boolean, parent?: Incident) {
  if (
    report.status !== "REPORTED" ||
    report.createdAt !== report.associatedAt ||
    report.incidentVersion === undefined
  )
    return false;
  // Para el titular sin permiso global, la proyección solo incluye la versión si puede corregir la categoría.
  return (
    !staff ||
    !!(
      parent &&
      parent.incidentId === report.incidentId &&
      parent.status === "PENDING" &&
      parent.reportCount === 1
    )
  );
}
export function newReport(fields: ReportFields): ReportInput {
  return {
    title: textLength(fields.title, 5, 150, "Título"),
    description: textLength(fields.description, 10, 5000, "Descripción"),
    coordinates: coordinates(fields.position),
    ...(fields.categoryId ? { categoryId: selected(fields.categoryId, "una categoría activa") } : {}),
  };
}
export function updateReport(
  fields: ReportFields,
  base: Report,
  allowCategory: boolean
): Partial<ReportInput> {
  const patch: Partial<ReportInput> = {};
  const next = newReport(fields);
  if (next.title !== base.title) patch.title = next.title;
  if (next.description !== base.description) patch.description = next.description;
  const before = base.location.coordinates;
  if (
    next.coordinates.latitude !== before.latitude ||
    next.coordinates.longitude !== before.longitude ||
    (next.coordinates.accuracyMeters ?? null) !== (before.accuracyMeters ?? null)
  ) {
    patch.coordinates = next.coordinates;
  }
  if (allowCategory && (base.category?.id ?? "") !== fields.categoryId)
    patch.categoryId = next.categoryId ?? null;
  nonEmptyPatch(patch);
  return patch;
}
export function rebaseReport(original: Report, current: Report, draft: ReportFields): ReportFields {
  const before = reportFields(original),
    after = reportFields(current);
  return {
    title: before.title === draft.title ? after.title : draft.title,
    description: before.description === draft.description ? after.description : draft.description,
    categoryId: before.categoryId === draft.categoryId ? after.categoryId : draft.categoryId,
    position:
      JSON.stringify(before.position) === JSON.stringify(draft.position) ? after.position : draft.position,
  };
}
