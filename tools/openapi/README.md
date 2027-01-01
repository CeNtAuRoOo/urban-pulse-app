# Herramientas OpenAPI

Ejecuta estos comandos desde la raíz con PowerShell 7, Node 24 y npm 11 o 12. El script instala las dependencias con `npm ci` si falta la CLI local o Swagger UI. Después de cambiar el lockfile, actualízalas con `npm --prefix tools/openapi ci`.

| Comando | Función |
| --- | --- |
| `./scripts/openapi.ps1 -Validate` | Valida las cuatro fuentes, genera los bundles de dominio y auditoría y valida ambos. Comprueba los contratos HTTP, ejemplos y esquemas de eventos. Es la ruta de CI |
| `./scripts/openapi.ps1 -Swagger` | Genera la referencia y abre el servidor local de Swagger UI |
| `./scripts/openapi.ps1` | Genera los bundles públicos de dominio y auditoría y la referencia HTML con la [plantilla de ReDoc](../../docs/api/redoc-template.hbs) |

El [contrato de contexto](../../docs/api/urban-context-service/openapi.json) se genera desde FastAPI. Usa `./scripts/openapi.ps1 -Context` con Python 3.13 y uv para actualizarlo. `./scripts/openapi.ps1 -Context -Validate` compara el JSON sin escribirlo. En CI, pytest contrasta el esquema de la aplicación con el fichero publicado en el job de contexto.

Edita las [fuentes modulares](../../docs/api/backend/base-openapi.yaml) y los contratos de [auditoría](../../docs/api/audit-service/openapi.yaml) y [delegación](../../docs/api/internal/openapi.yaml). Los archivos `docs/api/openapi.yaml`, `docs/api/audit-service/bundle.yaml` y `docs/api/openapi.html` quedan fuera de Git. La validación funciona desde un checkout sin derivados y deja el HTML intacto.

El [lockfile](package-lock.json) fija Redocly, Swagger UI y sus dependencias. La [referencia de Node](.node-version) se usa en CI. Al actualizar versiones revisa el manifiesto, el lockfile y los avisos de seguridad.

## Probar las tres API con Swagger UI

1. Comprueba los puertos y utiliza un proyecto de [integración](../../scripts/README.md) desechable con `./scripts/run.ps1 -Mode integration -Build -Seed -Web`. Espera al estado saludable y al fin del seed. Las plantillas sintéticas permiten el origen exacto `http://127.0.0.1:8890`. Para desarrollo añade ese origen a `CORS_ALLOWED_ORIGINS` de cada servicio Java y `CONTEXT_CORS_ORIGINS` del contexto, conservando los orígenes del cliente. El perfil de auditoría independiente en 8082 no forma parte del selector.
2. En otra consola ejecuta `./scripts/openapi.ps1 -Swagger` y abre [Swagger UI](http://127.0.0.1:8890/). El servidor lee la composición local al arrancar. Reinícialo tras cambiar las fuentes. ReDoc sigue en `docs/api/openapi.html`.
3. En «Dominio municipal» usa el login de una cuenta sintética de [desarrollo](../../docs/development.md#recorridos-del-cliente). Con **Authorize** pega solo el valor de `accessToken`, sin escribir el prefijo Bearer. Prueba **Try it out** y **Execute** sobre `GET /analytics/statistics` con rol operativo. La petición sale a 8080. Prueba `GET /audit-events` con ADMIN o AUDITOR en 8081 y `GET /api/v1/datasets` con cuenta verificada en 8083. Al cambiar de contrato introduce de nuevo la autorización. Sin token la lectura protegida devuelve 401.
4. Usa **Logout** en el cuadro de autorización, cierra la pestaña y pulsa Ctrl+C en la consola. Sin `-Swagger` no se abre el puerto. Ningún contenedor publica esta interfaz. Los ejemplos curl y las respuestas del navegador pueden contener el token. Evita capturarlos o copiarlos a informes.

El servidor acepta GET en loopback sobre una lista cerrada. `swagger-ui-dist` 5.36.0 (Apache-2.0) proporciona JavaScript y CSS locales. No hay CDN, proxy, canales internos, operaciones futuras ni validador externo. El [ADR-023](../../docs/adr/ADR-023-swagger-local.md) explica los límites. Los cuatro contratos declaran MIT en `info.license`. OpenAPI 3.0 utiliza nombre y URL de [LICENSE](../../LICENSE), y 3.1 utiliza nombre e identificador SPDX. Se mantienen los derechos independientes de los proveedores, datos, imágenes y mapas.

## Revisión de dependencias

El 20/12/2026 se actualizó `cross-spawn` a 7.1.2. Con Redocly 2.16.0 quedaban 14 avisos de desarrollo, 3 altos y 11 moderados. La regla `info-license` avisaba en las tres fuentes y en el YAML público porque entonces faltaba la declaración.

El 31/12/2026 se corrigió la licencia y se validaron las cuatro fuentes y ambos bundles. Con la CLI 2.16.0 y el parche de `ws` quedaban cinco avisos altos y once moderados en el árbol de desarrollo, entre ellos los de la CLI y sus dependencias. Se eligió `@redocly/cli` 2.99.0 (MIT), compatible con Node 24, tras comprobar que los dos YAML generados eran idénticos byte a byte. El nuevo paquete integra el motor de documentación. Se retiró el ajuste de `styled-components`, que ha dejado de estar en el árbol de npm. Las pruebas de contratos y eventos ahora declaran directamente los validadores que importan, `@redocly/ajv` 8.18.3 y `ajv-formats` 3.0.1 (MIT), con las versiones que ya usaban. `npm --prefix tools/openapi audit` devolvió cero avisos para las dependencias declaradas. El análisis de npm no cubre por separado el código empaquetado dentro de la CLI.

El [ajuste de npm](.npmrc) desactiva los scripts automáticos de instalación de estas herramientas, incluido el de `@scarf/scarf`, dependencia de Swagger UI. La generación explícita usa `--inlineBundle` y la plantilla prescinde de fuentes remotas y conserva la atribución de Redocly en texto. La referencia de ReDoc se puede abrir como archivo local sin CDN. Repite `npm --prefix tools/openapi ci` tras actualizar las herramientas y ejecuta la validación y la generación antes de usarlas.
