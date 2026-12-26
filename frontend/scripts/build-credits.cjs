// Los avisos deben viajar con la SPA y los paquetes Hermes, sin depender de node_modules en ejecución.
const fs = require("node:fs");
const path = require("node:path");
const root = path.resolve(__dirname, "..");
const read = (...parts) =>
  fs
    .readFileSync(path.join(root, ...parts), "utf8")
    .replaceAll("\r\n", "\n")
    .trim();
const entries = new Map();
function add(label, text) {
  const names = entries.get(text) ?? [];
  names.push(label);
  entries.set(text, names);
}
const icons = JSON.parse(read("node_modules", "@react-native-vector-icons/lucide", "package.json"));
// El adaptador solo distribuye su propio aviso MIT. El de los dibujos procede de
// https://github.com/lucide-icons/lucide/blob/0.576.0/LICENSE
if (icons.devDependencies["lucide-static"] !== "0.576.0")
  throw new Error("Revisar procedencia y licencia de Lucide.");
add("Manrope", read("node_modules", "@expo-google-fonts/manrope", "LICENSE_FONT"));
add("Lucide y Feather", read("src/design/LUCIDE-LICENSE"));
add("Leaflet", read("src/maps/LEAFLET-LICENSE"));
for (const name of Object.keys(require("../package.json").dependencies)) {
  if (name === "leaflet") continue;
  const source = ["expo-router", "@expo/ui"].includes(name) ? "expo" : name;
  add(name, read("node_modules", source, "LICENSE"));
}
const notices = Array.from(entries, ([text, packages]) => ({ packages, text }));
const target = "src/design/licenses.json";
const json = JSON.stringify(notices, null, 2);
if (process.argv.includes("--check")) {
  if (read(target) !== json)
    throw new Error("Revisa los avisos y regenera con node scripts/build-credits.cjs");
} else fs.writeFileSync(path.join(root, target), json + "\n");
console.log("Avisos de recursos y dependencias de ejecución", notices.length);
