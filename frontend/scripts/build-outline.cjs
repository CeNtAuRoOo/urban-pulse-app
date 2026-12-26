// Derivado cartográfico para el visor. No interviene en la autorización ni en la validación del territorio.
const fs = require("node:fs");
const path = require("node:path");
const root = path.resolve(__dirname, "..");
const sql = fs.readFileSync(
  path.join(root, "../backend/src/main/resources/db/migration/V1__initial_schema.sql"),
  "utf8"
);
const literal = sql.split("CREATE FUNCTION map_outline_v1()")[1]?.match(/SELECT '([^']+)'::polygon/)?.[1];
if (!literal) throw new Error("Falta el contorno provincial de V1.");
const points = Array.from(literal.matchAll(/\(([^,()]+),([^,()]+)\)/g), ([, x, y]) => [Number(x), Number(y)]);
if (points.length !== 12339 || !points.flat().every(Number.isFinite))
  throw new Error("Revisar el origen y la atribución del contorno en DD-004.");

// Douglas-Peucker sobre el sistema local de DD-004, con una tolerancia de 20 m en pantalla.
function reduce(first, last) {
  const [x, y] = points[first],
    dx = points[last][0] - x,
    dy = points[last][1] - y;
  const length = dx * dx + dy * dy;
  let max = 20,
    middle;
  for (let i = first + 1; i < last; i++) {
    const u = points[i][0] - x,
      v = points[i][1] - y;
    const t = length ? Math.min(1, Math.max(0, (u * dx + v * dy) / length)) : 0;
    const distance = Math.hypot(u - t * dx, v - t * dy);
    if (distance > max) {
      middle = i;
      max = distance;
    }
  }
  return middle ? [...reduce(first, middle), ...reduce(middle, last)] : [points[first]];
}
const degrees = 180 / (6371008.8 * Math.PI);
const round = (n) => Number(n.toFixed(5));
const polygon = reduce(0, points.length - 1).map(([x, y]) => [
  round(y * degrees + 36.75),
  round((x * degrees) / Math.cos((36.75 * Math.PI) / 180) - 4.5),
]);
const attribution = "Unidades Administrativas, descarga 2026-11-10, CC-BY 4.0 ign.es";
const output =
  "// " +
  attribution +
  ". Derivado simplificado por scripts/build-outline.cjs. Véase DD-004.\nexport const outline=" +
  JSON.stringify(polygon) +
  ";\n";
const file = path.join(root, "src/maps/outline.ts");
if (process.argv.includes("--check")) {
  if (output !== fs.readFileSync(file, "utf8").replaceAll("\r\n", "\n"))
    throw new Error("El contorno local no corresponde a V1.");
} else fs.writeFileSync(file, output);
console.log("Contorno provincial para el visor ·", polygon.length, "puntos.");
