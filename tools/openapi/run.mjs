import { spawnSync } from 'node:child_process';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const toolsDirectory = dirname(fileURLToPath(import.meta.url));
const repositoryRoot = resolve(toolsDirectory, '../..');
const command = process.argv[2];

function fail(message) {
  throw new Error(message);
}

function run(executable, args) {
  const result = spawnSync(executable, args, {
    cwd: repositoryRoot,
    env: { ...process.env, REDOCLY_TELEMETRY: 'off' },
    stdio: 'inherit',
    shell: false,
  });
  if (result.error) fail(`No se pudo ejecutar ${executable}: ${result.error.message}`);
  if (result.signal) fail(`${executable} terminó por la señal ${result.signal}.`);
  if (result.status !== 0) fail(`Falló ${args[1]} (código ${result.status}).`);
}

const source = 'docs/api/backend/base-openapi.yaml';
const yaml = 'docs/api/openapi.yaml';
const auditBundle = 'docs/api/audit-service/bundle.yaml';
const html = 'docs/api/openapi.html';
const redocly = (...args) => run(process.execPath, [
  resolve(toolsDirectory, 'node_modules/@redocly/cli/bin/cli.js'), ...args,
]);

if (command !== 'generate' && command !== 'validate') {
  fail('Usa npm run generate o npm run validate.');
}

if (command === 'validate') {
  redocly('lint', source, 'docs/api/audit-service/openapi.yaml', 'docs/api/internal/openapi.yaml',
    'docs/api/urban-context-service/openapi.json');
}
redocly('bundle', source, '-o', yaml);
redocly('bundle', 'docs/api/audit-service/openapi.yaml', '-o', auditBundle);
if (command === 'validate') {
  redocly('lint', yaml, auditBundle);
} else {
  redocly('build-docs', yaml, '-o', html, '--inlineBundle', '--template', 'docs/api/redoc-template.hbs');
}
