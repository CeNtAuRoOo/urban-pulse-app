// Copia únicamente el contrato de transporte, nunca entidades ni dependencias Maven.
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
const root = new URL('../../', import.meta.url);
const relative = 'src/main/java/es/grupo18/urbanpulse/audit/messaging/';
for (const name of ['AuditMessage.java','EventContract.java','EventRulesV2.java','InvalidEventException.java']) {
  const content = readFileSync(new URL('audit-service/' + relative + name, root), 'utf8');
  const target = new URL('backend/' + relative + name, root);
  if (process.argv.includes('--check')) {
    if (readFileSync(target, 'utf8') !== content) throw new Error('Contrato productor desactualizado: ' + name);
  } else {
    mkdirSync(new URL('backend/' + relative, root), {recursive:true});
    writeFileSync(target, content);
  }
}
