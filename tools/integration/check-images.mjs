// Barrera de despliegue local antes de activar el publicador. No arranca ni descarga imágenes.
import { execFileSync } from 'node:child_process';
import assert from 'node:assert/strict';

const [producer, ...consumers] = process.argv.slice(2);
assert.ok(producer && consumers.length, 'Uso: node check-images.mjs IMAGEN_DOMINIO IMAGEN_AUDITORÍA [...]');
function label(image, role) {
  const format = '{{index .Config.Labels "es.urbanpulse.audit.' + role + '"}}';
  return execFileSync('docker', ['image', 'inspect', '--format', format, '--', image], {encoding:'utf8'}).trim();
}
const expected = label(producer, 'requires');
assert.equal(expected, 'v2-catalog-changes', 'Productor sin capacidad conocida');
for (const image of consumers) {
  assert.equal(label(image, 'accepts'), expected, 'Lector incompatible. No activar el publicador.');
}
console.log('Todos los lectores admiten el catálogo ' + expected);
