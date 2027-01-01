const smoke = ["citizen", "operator", "audit", "map", "processing", "duplicates", "write"];
const baseline = ["base-1", "base-2", "management", "arrival"];
const exploratory = ["load", "stress", "spike", "soak"];

export function plan(mode, selection) {
  if (mode === "partial") {
    const names = (selection ?? "").split(",").map(value => value.trim().toLowerCase());
    const allowed = [...smoke, ...baseline];
    if (names.some(name => !allowed.includes(name))) {
      throw new Error("Escenarios disponibles: " + allowed.join(", "));
    }
    return new Set(names);
  }
  if (selection !== undefined) throw new Error("Usa -Suite o -Scenario por separado.");
  if (mode === "dashboard") return new Set(["cache-off", "cache-on"]);
  if (mode === "smoke") return new Set(smoke);
  if (mode === "acceptance") return new Set([...smoke, ...baseline]);
  if (mode === "explore") return new Set(exploratory);
  if (exploratory.includes(mode)) return new Set([mode]);
  throw new Error("Batería k6 desconocida: " + mode);
}
