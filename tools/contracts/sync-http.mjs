// Los dos servicios se construyen por separado. Las utilidades comunes no dependen del dominio.
import {existsSync, mkdirSync, readFileSync, writeFileSync} from 'node:fs';

const root = new URL('../../', import.meta.url);
const shared = 'src/main/java/es/grupo18/urbanpulse/shared/';
for (const file of ['pagination/CursorCodec.java', 'pagination/CursorPage.java', 'security/HttpOrigins.java',
                    'web/HttpInputs.java', 'observability/ConsoleFields.java',
                    'observability/OperationsConfiguration.java', 'observability/OperationMetrics.java']) {
  const source = readFileSync(new URL('backend/' + shared + file, root), 'utf8').replaceAll('\r\n', '\n');
  const target = new URL('audit-service/' + shared + file, root);
  if (process.argv.includes('--check')) {
    if (readFileSync(target, 'utf8').replaceAll('\r\n', '\n') !== source) {
      throw new Error('Implementación HTTP sin sincronizar en auditoría: ' + file);
    }
  } else {
    mkdirSync(new URL('.', target), {recursive: true});
    if (!existsSync(target) || readFileSync(target, 'utf8').replaceAll('\r\n', '\n') !== source) {
      writeFileSync(target, source);
    }
  }
}
