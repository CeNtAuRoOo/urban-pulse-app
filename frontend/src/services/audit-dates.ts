const day = 86_400_000;

export function auditDates(now = new Date()) {
  return {
    fromDate: new Date(now.getTime() - 30 * day).toISOString().slice(0, 10),
    toDate: now.toISOString().slice(0, 10),
  };
}

export function auditRangeError(from?: string, to?: string) {
  if (!from || !to) return "Indica ambas fechas para calcular las estadísticas.";
  if (from > to) return "El final debe ser igual o posterior al inicio.";
  if (Date.parse(to) - Date.parse(from) > 30 * day) return "Selecciona un máximo de 31 días, incluidos ambos extremos.";
}
