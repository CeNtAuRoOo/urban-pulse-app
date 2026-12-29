# Herramientas OpenAPI

Ejecuta estos comandos desde la raíz con PowerShell 7, Node 24 y npm 11 o 12. El script instala las dependencias con `npm ci` si falta la CLI local. Después de cambiar el lockfile, actualízalas con `npm --prefix tools/openapi ci`.

| Comando | Función |
| --- | --- |
| `./scripts/openapi.ps1 -Validate` | Valida las cuatro fuentes, genera el YAML público y lo valida. Comprueba los contratos HTTP, ejemplos y esquemas de eventos. Es la ruta de CI |
| `./scripts/openapi.ps1` | Genera el YAML público y la referencia HTML con la [plantilla de ReDoc](../../docs/api/redoc-template.hbs) |

El [contrato de contexto](../../docs/api/urban-context-service/openapi.json) se genera desde FastAPI. Usa `./scripts/openapi.ps1 -Context` con Python 3.13 y uv para actualizarlo. `./scripts/openapi.ps1 -Context -Validate` compara el JSON sin escribirlo. En CI, pytest contrasta el esquema de la aplicación con el fichero publicado en el job de contexto.

Edita las [fuentes modulares](../../docs/api/backend/base-openapi.yaml) y los contratos de [auditoría](../../docs/api/audit-service/openapi.yaml) y [delegación](../../docs/api/internal/openapi.yaml). Los archivos `docs/api/openapi.yaml` y `docs/api/openapi.html` quedan fuera de Git. La validación funciona desde un checkout sin derivados y deja el HTML intacto.

El [lockfile](package-lock.json) fija Redocly y sus dependencias. La [referencia de Node](.node-version) se usa en CI. Al actualizar versiones revisa el manifiesto, el lockfile y los avisos de seguridad.

## Última revisión de dependencias documentada

El 20/12/2026 se actualizó `cross-spawn` a 7.1.2. Con Redocly 2.16.0 quedaban 14 avisos de desarrollo, 3 altos y 11 moderados. La regla `info-license` avisaba en las tres fuentes y en el YAML público porque las API carecen de licencia de distribución declarada.
