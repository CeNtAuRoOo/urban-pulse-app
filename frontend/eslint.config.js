const { defineConfig, globalIgnores } = require("eslint/config");
const expoConfig = require("eslint-config-expo/flat");

module.exports = defineConfig([
  expoConfig,
  {
    files: ["scripts/*.cjs"],
    languageOptions: { sourceType: "commonjs", globals: { __dirname: "readonly", Buffer: "readonly" } },
  },
  globalIgnores(["dist/*", ".expo/*"]),
]);
