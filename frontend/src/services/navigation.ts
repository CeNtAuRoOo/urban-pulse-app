import type { Href } from "expo-router";
import { uuid } from "./validation";

const listings: Record<string, string> = {
  "/reports": "Mis reportes",
  "/profile": "Mi perfil",
  "/urban-assets": "Activos urbanos",
  "/dashboard": "Panel municipal",
  "/review": "Revisión de reportes",
  "/incidents": "Incidencias",
  "/departmental": "Mi departamento",
  "/assigned": "Mi trabajo",
  "/map": "Mapa de incidencias",
  "/users": "Usuarios",
  "/departments": "Departamentos",
  "/categories": "Categorías",
  "/staff-invitations": "Invitaciones",
  "/audit": "Auditoría",
};
const detailNames: Record<string, string> = {
  reports: "Detalle del reporte",
  incidents: "Detalle de incidencia",
  users: "Ficha de usuario",
  categories: "Categoría",
  departments: "Departamento",
  audit: "Evento de auditoría",
  "staff-invitations": "Invitación",
};
/** Evita guardar el título de un reporte o la identidad de una persona en el historial del navegador. */
export function screenTitle(path: string) {
  const [, section, id, sub] = path.split("/");
  if (path === "/reports/new") return "Nuevo reporte";
  if (path === "/staff-invitations/new") return "Nueva invitación";
  if (sub === "teams") return "Equipo";
  if (id && Object.hasOwn(detailNames, section)) return detailNames[section];
  return Object.hasOwn(listings, path) ? listings[path] : "Área personal";
}
/** El parámetro de retorno nunca contiene filtros personales ni cursores. */
export function returnTarget(value: unknown, fallback = "/reports") {
  const raw = typeof value === "string" ? value : "";
  if (Object.hasOwn(listings, raw)) return { href: raw as Href, label: listings[raw] };
  const [, list, id, ...rest] = raw.split("/");
  if (
    raw.startsWith("/") &&
    id &&
    uuid(id) &&
    rest.length === 0 &&
    (list === "reports" || list === "incidents" || list === "departments")
  ) {
    return {
      href: raw as Href,
      label: list === "reports" ? "Reporte" : list === "incidents" ? "Incidencia" : "Departamento",
    };
  }
  return { href: fallback as Href, label: listings[fallback] };
}
export function reportHref(id: string, from = "/reports"): Href {
  return `/reports/${id}?from=${encodeURIComponent(returnTarget(from).href.toString())}` as Href;
}
export function incidentHref(id: string, from = "/incidents"): Href {
  return `/incidents/${id}?from=${encodeURIComponent(returnTarget(from, "/incidents").href.toString())}` as Href;
}
export function createReportHref(from = "/reports"): Href {
  return `/reports/new?from=${encodeURIComponent(returnTarget(from).href.toString())}` as Href;
}
export const scrollPositions = new Map<string, number>();
const views = new Map<string, unknown>();
export function savedView<T>(key: string | undefined, initial: T): T {
  return key && views.has(key) ? (views.get(key) as T) : initial;
}
export function saveView<T>(key: string | undefined, value: T) {
  if (!key) return;
  if (views.size >= 50 && !views.has(key)) views.delete(views.keys().next().value!);
  views.set(key, value);
}
export function clearNavigation() {
  views.clear();
  scrollPositions.clear();
}
