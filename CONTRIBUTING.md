# Guía de contribución

UrbanPulse se desarrolla de forma incremental, revisando **el dominio y OpenAPI como una especificación conjunta** antes de implementar cada tag. El backend municipal se organiza por módulos de negocio. El servicio de auditoría mantiene su propio registro. Los servicios Java usan Flyway y [contexto urbano](urban-context-service/README.md) usa Alembic.

## Flujo de trabajo

1. Actualizar las referencias con `git fetch origin`, conservando los cambios locales existentes.
2. Crear desde `origin/main` una rama específica para la funcionalidad, corrección, refactor o documentación.
3. Revisar los requisitos, ADR, diagramas y contrato OpenAPI del ámbito afectado.
4. Implementar exclusivamente el alcance acordado (migración, modelo, DTO, servicio, seguridad, controladores y pruebas cuando correspondan).
5. Hacer commits pequeños y descriptivos.
6. Ejecutar las comprobaciones pertinentes y registrar **resultados reales, con fecha y entorno**; no extrapolar resultados anteriores a refactors posteriores.
7. Abrir Pull Request contra `main`, solicitar revisión y fusionar solo tras la aprobación.

## Ramas y commits

Prefijos de rama: `feature/`, `fix/`, `docs/`, `refactor/`, `test/`, `ci/`.

Usar **Conventional Commits** con tipo inglés y descripción en español: `tipo(scope): descripción del cambio`, con scope opcional. Ejemplos:

```text
feat(backend): añadir endpoint para crear incidencias
fix(backend): corregir validación de incidencias
refactor(backend): reorganizar paquetes por módulos
test(backend): ampliar pruebas de canje concurrente
docs(diagrams): actualizar las vistas Mermaid de organización
docs(adr): registrar las decisiones de permisos
ci: configurar comprobaciones automatizadas
```

## Dominio–OpenAPI: revisión conjunta por tag

El [modelo de dominio](docs/domain-model.md) distingue entre el diseño y las funcionalidades implementadas. El [inventario de diagramas](docs/diagrams/README.md) enlaza una fuente Mermaid por vista. Los diagramas relacionales recogen entidades, claves y cardinalidades. El catálogo de clases muestra los tipos sin conectores UML.

1. Analizar requisitos y casos de uso, incluidos los componentes aplazados del enunciado.
2. Leer `docs/api/backend/paths/<tag>.yaml`, los esquemas de `components/schemas/` y la [guía de API](docs/api/README.md).
3. Contrastar **las dos vistas del dominio**: tipos, nulabilidad, restricciones, cardinalidades, roles, transiciones y persistencia; no dar por implementado lo dibujado.
4. Resolver divergencias con los [ADR](docs/adr/README.md) o registrar una nueva decisión cuando afecte a la arquitectura.
5. Actualizar en el mismo PR las fuentes `.mmd` afectadas, los YAML modulares, el modelo de dominio, los ADR y las pruebas pertinentes. Revisar los SVG generados en local y conservarlos fuera de Git.
6. Implementar solo las entidades necesarias en cada tag; no añadir todas las tablas previstas anticipadamente ni usar `ddl-auto=update`.
7. Describir con precisión qué se implementó, qué se probó y qué permanece como diseño o tarea futura.

## Verificaciones por ámbito

**Frontend**, desde `frontend/`:

```bash
npm ci
npm test
npx tsc --noEmit
npm run lint
env EXPO_NO_DOTENV=1 $(grep '^EXPO_PUBLIC_' ../scripts/env/frontend.test.env) npx expo export --platform web
```

Como mantenimiento opcional, `npx expo install --check` consulta las recomendaciones actuales de Expo; puede pedir parches nuevos y no forma parte de los checks obligatorios de CI.

Para **backend, auditoría, contexto, contratos y k6** seguir la [secuencia única de comprobaciones locales](backend/README.md) desde la raíz. Incluye las herramientas fijadas por versión, la instalación con lockfile, ambos perfiles de integración, doclint, sincronización de clases y esquemas v1/v2, Redocly, sintaxis, pruebas sin red y los ensayos con imágenes. Revisar recuentos y omisiones en los informes XML y distinguir configuración de Compose, arranque e ingesta comprobada.

Editar las [fuentes modulares](docs/api/README.md#validar-y-regenerar) y ejecutar `./scripts/openapi.ps1 -Validate`. Para eventos, sincronizar con `./scripts/events.ps1 -Generate` y comprobar con `-Check`. Consultar la [guía de scripts](scripts/README.md) para seleccionar pruebas.

Las migraciones instaladas en bases conservables son inmutables. Coordinar las nuevas versiones entre ramas y ensayarlas tanto en una BD vacía como desde el esquema anterior sobre copias desechables. Consultar [instalación y archivo](docs/deployment.md). El SQL sintético pertenece exclusivamente al entorno Compose. Los tests ordinarios utilizan PostgreSQL efímero y dobles S3.

Para **observabilidad**, contrasta los [indicadores](docs/observability.md) con los nombres exportados, los permisos, las unidades y los paneles. Comprueba INFO y DEBUG con datos sintéticos, la denegación sin clave y la aplicación sin visores. Ejecuta `./scripts/test.ps1 -Target tools` y los perfiles afectados. Al cambiar una utilidad Java compartida, edita la fuente del dominio y ejecuta `node tools/contracts/sync-http.mjs`. Valida con `node tools/contracts/sync-http.mjs --check`. Conserva los informes locales fuera de Git y resume en [pruebas](docs/testing.md) las condiciones de la medición.

La [licencia MIT](LICENSE) del código propio se incluye en ambos JAR y en la distribución Python. Cuando el equipo confirme año y titulares, actualiza la línea de copyright de la raíz y sincroniza `backend/src/main/resources/META-INF/LICENSE`, `audit-service/src/main/resources/META-INF/LICENSE` y `urban-context-service/LICENSE`. El test de herramientas comprueba la igualdad de los cuatro textos. Mantén también `info.license` en las tres fuentes OpenAPI 3.0 y en el generador FastAPI 3.1. Conserva los avisos independientes de terceros. Verifica los contratos públicos en [Swagger UI local](tools/openapi/README.md) sin guardar credenciales ni derivados.

## Pull Requests

Usar la [plantilla](.github/pull_request_template.md): descripción, tipo, alcance, pruebas, checklist e issue asociado cuando exista. Para un tag funcional, incluir operaciones y DTO revisados, entidades/relaciones comprobadas, decisiones abiertas, migraciones, pruebas ejecutadas y compatibilidad con otros tags.

Si el PR modifica **solo documentación**, dejarlo explícito y comprobar contenido y enlaces. Al cambiar una vista, revisar la [generación local](docs/diagrams/README.md#generación-local) y la legibilidad del resultado. Indicar qué se ha ejecutado. Cuando se reorganizan paquetes, actualizar rutas de ejemplos, tests y arquitectura antes de completar el PR.

## Documentación

Mantener sincronizados OpenAPI, dominio, ADR y gráficos **cada vez que cambie una regla o entidad relevante**. Los cambios arquitectónicos importantes requieren ADR nuevo o revisión explícita del correspondiente. No reproducir informes temporales de Codex en enlaces de documentación permanente: su información verificable se consolida en los documentos estables del proyecto.
