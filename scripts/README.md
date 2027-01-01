# Comandos de UrbanPulse

Ejecuta los ejemplos desde la raíz con PowerShell 7. Para arrancar la aplicación necesitas Docker con contenedores Linux y Compose v2. Prepara la [configuración local](../docs/development.md) para los modos de desarrollo.

## Arrancar y detener

| Comando | Servicios |
| --- | --- |
| `./scripts/run.ps1 -Build` | `dev` por defecto. Expo, backend, auditoría, contexto con ingesta, bases de datos, RabbitMQ y Mailpit |
| `./scripts/run.ps1 -Mode backend` | El mismo entorno de desarrollo sin Expo |
| `./scripts/run.ps1 -Mode audit` | Auditoría, su base, RabbitMQ y un doble HTTP de identidad |
| `./scripts/run.ps1 -Mode integration` | Tres imágenes de despliegue, ingesta, tres bases, RabbitMQ y Mailpit con configuración sintética. Añade `-Seed` para cargar datos de ejemplo y `-Web` para incluir Expo |

Cada servicio tiene su propia `.env.development`. [compose.env](env/compose.env) aporta la infraestructura local. [backend.integration.env](env/backend.integration.env), [audit.integration.env](env/audit.integration.env), [audit.independent.env](env/audit.independent.env), [urban-context-service.integration.env](env/urban-context-service.integration.env) y [frontend.test.env](env/frontend.test.env) contienen datos sintéticos. Ningún modo carga `.env.production`.

Cada modo selecciona perfiles del mismo [compose.yaml](../compose.yaml) y un proyecto `urban-pulse-<modo>`. El de integración se llama `urban-pulse-integration-context` para evitar reutilizar volúmenes de la V1 con el catálogo antiguo. Detén el modo anterior antes de cambiar porque comparten puertos. Usa `-Build` para reconstruir las imágenes.

**Cada arranque de `dev` o `backend` renueva dominio, auditoría y RabbitMQ. El volumen de contexto se conserva.** Se crean volúmenes separados para PostGIS, PostgreSQL de auditoría y RabbitMQ y se carga el juego de ejemplo. Las cachés de dependencias se conservan. Los modos manuales `audit` e `integration` mantienen sus propios volúmenes entre arranques.

```powershell
./scripts/run.ps1 -Mode backend -Action config
./scripts/run.ps1 -Mode backend -Action status
./scripts/run.ps1 -Mode backend -Action logs
./scripts/run.ps1 -Mode backend -Action stop
```

En `integration` usa una sesión sin variables `CONTEXT_*` exportadas para que Compose respete el archivo sintético. Para separar datos, elige `-IntegrationProject up-context-<sufijo>` con 8 a 32 letras minúsculas o dígitos en todos los comandos y define `UP_INTEGRATION_PROJECT` con ese mismo nombre para las pruebas del cliente. Comprueba los puertos antes de empezar. Cambiar de proyecto no cambia los puertos.

Con la pila iniciada, `./scripts/run.ps1 -Mode integration -Action ingest` ejecuta una pasada puntual del conjunto sintético. En `dev` y `backend` comprueba antes `CONTEXT_SOURCES`, pues una selección real inicia descargas. La tarea respeta la exclusión del programador. [Intervalos y errores](../urban-context-service/README.md#publicación-municipal).

`config` comprueba la configuración sin imprimir secretos. `status` incluye los contenedores finalizados y `logs` sigue los registros. Solo `up`, la acción predeterminada, arranca los servicios.

### Observabilidad opcional

`-Observability` añade [Prometheus y Grafana](../compose.observability.yaml) al modo seleccionado. `dev`, `backend` e `integration` recogen los cuatro procesos. `audit` solo recoge auditoría. `-Action config` admite la misma opción. `status`, `logs` y `stop` incluyen los visores del proyecto aunque se omita el parámetro. Las interfaces se publican en loopback, por defecto en 9090 y 3000. [Acceso, configuración por servicio, retención y parada selectiva](../docs/observability.md#arranque-reproducible).

```powershell
./scripts/run.ps1 -Mode integration -Build -Seed -Observability
./scripts/run.ps1 -Mode integration -Action status -Observability
./scripts/run.ps1 -Mode integration -Observability -LogLevel DEBUG
./scripts/run.ps1 -Mode integration -Action logs -Service audit-service -NoFollow
./scripts/run.ps1 -Mode integration -Action ingest -LogLevel DEBUG
./scripts/run.ps1 -Mode integration -Observability -LogLevel INFO
./scripts/run.ps1 -Mode integration -Action stop -Observability
```

`-LogLevel` acepta `INFO` y `DEBUG` en `up`, `config` e `ingest`. No requiere recompilación. `-Service` selecciona un proceso para leer su salida sin prefijos y `-NoFollow` termina después de las últimas 100 líneas. Consulta los [filtros JSON](../docs/observability.md#registros-json). Un arranque ordinario deja los visores detenidos.

## Pruebas

| Comando | Alcance |
| --- | --- |
| `./scripts/test.ps1 -Docker` | Dominio y auditoría con Maven y Java en Docker, unitarias, integración y Javadoc. Incluye contexto en Docker |
| `./scripts/test.ps1` | Mismas pruebas con Maven y Java locales. Contexto requiere Docker y Node 24 también en este modo |
| `./scripts/test.ps1 -Target backend -Unit` | Solo las unitarias del dominio |
| `./scripts/test.ps1 -Target audit -Integration` | Ciclo Maven `verify` con integración, incluidas las unitarias, sin Javadoc |
| `./scripts/test.ps1 -Target context -Docker` | Paquete Python, Ruff, pytest, contrato, migración y PostGIS en un proyecto temporal. Admite `-Unit` o `-Integration` |
| `./scripts/test.ps1 -Target tools` | Utilidades Node y Python |
| `./scripts/test.ps1 -Target independent` | Auditoría con el doble de identidad |
| `./scripts/test.ps1 -Target e2e` | Integración real entre servicios. Admite `-Seed` |
| `./scripts/k6.ps1 -Suite dashboard -Observability` | [Misma imagen con y sin caché](../k6/README.md#caché-del-panel-municipal) y contadores de servidor |
| `./scripts/k6.ps1 -Suite smoke` | Lecturas y una escritura en un laboratorio aislado |
| `./scripts/k6.ps1 -Suite acceptance -Observability` | [Carga monitorizada](../k6/README.md#monitorización-en-directo) en un proyecto propio con puertos dinámicos |
| `./scripts/k6.ps1 -Scenario citizen,map` | Solo los escenarios seleccionados |

En las pruebas Java, `-Docker` usa Maven en contenedor. Monta en lectura las fuentes, el POM y los datos de prueba. Compila dentro del contenedor y copia los informes de Surefire y Failsafe a `target/` del módulo. La caché Maven tiene un volumen propio. Las pruebas de integración necesitan acceso al socket de Docker para crear contenedores con Testcontainers. Usa esta opción solo con código de confianza y un motor local.

`-Unit` e `-Integration` admiten `-Target backend`, `audit`, `context` o `all`. Por ejemplo, `./scripts/test.ps1 -Target backend -Integration` usa el perfil `postgres-it` con Testcontainers. Las pruebas automáticas preparan su propio entorno, sin un arranque previo con `run.ps1`. Consulta los [requisitos del backend](../backend/README.md) y las [baterías de k6](../k6/README.md).

## Contratos y documentación

| Comando | Resultado |
| --- | --- |
| `./scripts/openapi.ps1 -Swagger` | Genera y sirve [Swagger UI local](../tools/openapi/README.md#probar-las-tres-api-con-swagger-ui) en 127.0.0.1:8890 hasta Ctrl+C |
| `./scripts/openapi.ps1` | Genera `docs/api/openapi.yaml`, `docs/api/audit-service/bundle.yaml` y `docs/api/openapi.html` |
| `./scripts/openapi.ps1 -Validate` | Valida las cuatro fuentes, genera y valida los dos bundles y comprueba ejemplos y contratos |
| `./scripts/openapi.ps1 -Context` | También regenera el JSON de FastAPI con uv y Python 3.13. Con `-Validate` lo compara sin sobrescribirlo |
| `./scripts/events.ps1 -Generate` | Sincroniza los esquemas v1 y v2 de RabbitMQ y las clases del productor |
| `./scripts/events.ps1 -Check` | Comprueba la sincronización de eventos sin modificar los contratos |
| `./scripts/diagrams.ps1` | Genera los SVG con Mermaid CLI. Admite `-Group c4`, `relational`, `classes`, `audit`, `context` o `system` |

La generación de eventos y OpenAPI utiliza Node 24 y las dependencias de `tools/openapi`. Si falta el paquete requerido, el comando instala las versiones del lockfile con `npm ci`.

Los comandos públicos viven en este directorio. `lib/` contiene funciones PowerShell compartidas. [Contratos](../tools/contracts/), [OpenAPI](../tools/openapi/) e [integración](../tools/integration/) contienen las utilidades que usan varios módulos. [RabbitMQ](../tools/rabbitmq/) reúne las herramientas de publicación y cuarentena. Los escenarios están en [k6](../k6/).
