import type { Category, Department, Team } from "@/types/api";
import { nonEmptyPatch, textLength, trimJava } from "@/services/validation";

export type Entry = Category | Department | Team;
export const names = {
  categories: { plural: "Categorías", singular: "Categoría", create: "Nueva categoría" },
  departments: { plural: "Departamentos", singular: "Departamento", create: "Nuevo departamento" },
  teams: { plural: "Equipos", singular: "Equipo", create: "Nuevo equipo" },
};
export type Catalog = keyof typeof names;
export function catalogFields(entry?: Entry) {
  return {
    name: entry?.name ?? "",
    code: entry && "code" in entry ? entry.code : "",
    description: entry?.description ?? "",
    active: entry?.active ?? true,
  };
}
type Fields = ReturnType<typeof catalogFields>;
export function catalogBody(kind: Catalog, fields: Fields, initial?: Entry) {
  const before = catalogFields(initial);
  const changes: Partial<Fields> = {};
  if (!initial || fields.name !== before.name)
    changes.name = textLength(fields.name, 2, kind === "categories" ? 100 : 120, "Nombre");
  if (kind !== "categories" && (!initial || fields.code !== before.code)) {
    const code = trimJava(fields.code);
    if (!/^[A-Za-z0-9_-]{2,20}$/.test(code))
      throw new Error("Usa de 2 a 20 letras sin acentos, números, guiones o guiones bajos en el código.");
    changes.code = code;
  }
  if (fields.description !== before.description)
    changes.description = textLength(fields.description, 0, 500, "Descripción");
  if (!initial || fields.active !== before.active) changes.active = fields.active;
  nonEmptyPatch(changes);
  return initial && "version" in initial ? { ...changes, expectedVersion: initial.version } : changes;
}
export function rebaseFields(original: Entry, current: Entry, fields: Fields) {
  const first = catalogFields(original),
    last = catalogFields(current);
  return {
    name: fields.name === first.name ? last.name : fields.name,
    code: fields.code === first.code ? last.code : fields.code,
    description: fields.description === first.description ? last.description : fields.description,
    active: fields.active === first.active ? last.active : fields.active,
  };
}
