import { dateRange, recentRange } from "@/services/dates";
import { uuid, textLength } from "@/services/validation";

export const emptyFilters = {
  fromDate: "",
  toDate: "",
  startTime: "",
  endTime: "",
  actorId: "",
  action: "",
  resourceType: "",
  resourceId: "",
  reportId: "",
  incidentId: "",
};
export type Filters = typeof emptyFilters;
export function recent() {
  return { ...emptyFilters, ...recentRange() };
}
function timestamp(date: string, time: string, end: boolean) {
  if (!date && time) throw new Error("Selecciona la fecha correspondiente a la hora indicada.");
  if (!date) return undefined;
  if (time && !/^([01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d{1,6})?)?$/.test(time))
    throw new Error("Indica la hora UTC en formato HH:MM o HH:MM:SS, con hasta seis decimales.");
  const clock = time || (end ? "23:59:59.999999" : "00:00:00");
  const seconds = clock.length === 5 ? clock + ":00" : clock;
  const [whole, fraction = ""] = seconds.split(".");
  return date + "T" + whole + "." + fraction.padEnd(6, "0") + "Z";
}
export function auditQuery(filters: Filters, statistics: boolean) {
  dateRange(filters.fromDate, filters.toDate, statistics);
  const fromDate = timestamp(filters.fromDate, filters.startTime.trim(), false);
  const toDate = timestamp(filters.toDate, filters.endTime.trim(), true);
  if (fromDate && toDate && fromDate > toDate)
    throw new Error("El instante final debe ser igual o posterior al inicial.");
  const identifiers = {
    actorId: filters.actorId.trim(),
    reportId: filters.reportId.trim(),
    incidentId: filters.incidentId.trim(),
  };
  if (Object.values(identifiers).some((value) => value && !uuid(value)))
    throw new Error("Usa el UUID completo para actor, reporte e incidencia.");
  return {
    fromDate,
    toDate,
    ...identifiers,
    action: textLength(filters.action, 0, 80, "Acción"),
    resourceType: textLength(filters.resourceType, 0, 80, "Tipo de recurso"),
    resourceId: textLength(filters.resourceId, 0, 128, "ID de recurso"),
  };
}
