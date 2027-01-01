// Servidor opcional para desarrollo. Nunca se copia en la imagen Nginx.
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { resolve } from 'node:path';

const assets = createRequire(import.meta.url)('swagger-ui-dist').getAbsoluteFSPath();
const files = new Map([
  ['/', ['text/html', new URL('./swagger.html', import.meta.url)]],
  ['/selector.js', ['text/javascript', new URL('./selector.js', import.meta.url)]],
  ['/swagger-ui.css', ['text/css', resolve(assets, 'swagger-ui.css')]],
  ['/swagger-ui-bundle.js', ['text/javascript', resolve(assets, 'swagger-ui-bundle.js')]],
  ['/domain.yaml', ['application/yaml', 'docs/api/openapi.yaml']],
  ['/audit.yaml', ['application/yaml', 'docs/api/audit-service/bundle.yaml']],
  ['/context.json', ['application/json', 'docs/api/urban-context-service/openapi.json']],
].map(([path, [type, source]]) => [path, { type, body: readFileSync(source) }]));

createServer((req, res) => {
  const file = files.get(req.url);
  if (!file || req.method !== 'GET' || req.headers.host !== '127.0.0.1:8890') {
    res.writeHead(404).end();
    return;
  }
  res.writeHead(200, {
    'Content-Type': file.type + '; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    'Content-Security-Policy': "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
      "img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; " +
      "connect-src 'self' http://127.0.0.1:8080/api/v1/ http://127.0.0.1:8081/api/v1/ http://127.0.0.1:8083/api/v1/",
  }).end(file.body);
}).listen(8890, '127.0.0.1', () => console.log('Swagger UI local en http://127.0.0.1:8890/ · Ctrl+C para cerrar.'));
