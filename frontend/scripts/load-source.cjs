// Load the actual TypeScript client in Node without another test dependency.
const fs = require("node:fs");
const ts = require("typescript");
const path = require("node:path");
const { parseEnv } = require("node:util");

// Los ensayos Node solo utilizan los orígenes sintéticos del repositorio.
const settings = parseEnv(
  fs.readFileSync(path.join(__dirname, "../../scripts/env/frontend.test.env"), "utf8")
);
process.env.EXPO_PUBLIC_API_URL = settings.EXPO_PUBLIC_API_URL;
process.env.EXPO_PUBLIC_AUDIT_API_URL = settings.EXPO_PUBLIC_AUDIT_API_URL;
process.env.EXPO_PUBLIC_CONTEXT_API_URL = settings.EXPO_PUBLIC_CONTEXT_API_URL;
module.exports = settings;
require.extensions[".ts"] = (module, filename) => {
  const source = fs.readFileSync(filename, "utf8");
  const compiled = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  });
  const load = module.require.bind(module);
  module.require = (name) =>
    load(name.startsWith("@/") ? path.resolve(__dirname, "../src", name.slice(2)) : name);
  module._compile(compiled.outputText, filename);
};
