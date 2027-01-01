const dayMs = 86_400_000;
function isoDay(date: Date) {
  return date.toISOString().slice(0, 10);
}
export function recentRange(now = new Date()) {
  return { fromDate: isoDay(new Date(now.getTime() - 30 * dayMs)), toDate: isoDay(now) };
}
function check(day: string) {
  const value = new Date(day + "T00:00:00Z");
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day) || !Number.isFinite(value.getTime()) || isoDay(value) !== day)
    throw new Error("Introduce una fecha válida con el formato AAAA-MM-DD.");
  return value.getTime();
}
export function dateRange(from: string, to: string, limited: boolean | number = false) {
  const start = from ? check(from) : null,
    end = to ? check(to) : null;
  if (start !== null && end !== null) {
    if (end < start) throw new Error("La fecha final debe ser igual o posterior a la inicial.");
    const max = typeof limited === "number" ? limited : 31;
    if (limited && end - start >= max * dayMs)
      throw new Error("Selecciona como máximo " + max + " días, incluidos el primero y el último.");
  } else if (limited) throw new Error("Indica las dos fechas para obtener las estadísticas.");
}
function localMidnight(day: string, offsetDays: number) {
  const [year, month, date] = day.split("-").map(Number);
  const local = new Date(0);
  local.setFullYear(year, month - 1, date + offsetDays);
  local.setHours(0, 0, 0, 0);
  return local;
}

/** Las bandejas muestran días locales. En los cambios de hora un día puede durar 23 o 25 horas.
 * La API recibe instantes UTC inclusivos, con precisión de microsegundos en el extremo superior.
 */
export function createdRange(from: string, to: string) {
  dateRange(from, to);
  const last = to ? new Date(localMidnight(to, 1).getTime() - 1) : null;
  return {
    createdFrom: from ? localMidnight(from, 0).toISOString() : undefined,
    createdTo: last?.toISOString().replace(/999Z$/, "999999Z"),
  };
}
