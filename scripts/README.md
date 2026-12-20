# Comandos de UrbanPulse

Ejecuta los ejemplos desde la raíz con PowerShell 7. Para arrancar la aplicación necesitas Docker con contenedores Linux y Compose v2. Prepara la [configuración local](../docs/development.md) para los modos de desarrollo.

## Arrancar y detener

| Comando | Servicios |
| --- | --- |
| `./scripts/run.ps1 -Build` | `dev` por defecto. Expo, backend, auditoría, bases de datos, RabbitMQ y Mailpit |
| `./scripts/run.ps1 -Mode backend` | El mismo entorno de desarrollo sin Expo |
| `./scripts/run.ps1 -Mode audit` | Auditoría, su base, RabbitMQ y un doble HTTP de identidad |
| `./scripts/run.ps1 -Mode integration` | Ambas imágenes de despliegue, dos bases, RabbitMQ y Mailpit con configuración sintética. Añade `-Seed` para cargar datos de ejemplo y `-Web` para incluir Expo |

Cada servicio tiene su propia `.env.development`. [compose.env](env/compose.env) aporta la infraestructura local. [backend.integration.env](env/backend.integration.env), [audit.integration.env](env/audit.integration.env), [audit.independent.env](env/audit.independent.env) y [frontend.test.env](env/frontend.test.env) contienen datos sintéticos. Ningún modo carga `.env.production`.

Cada modo selecciona perfiles del mismo [compose.yaml](../compose.yaml) y un proyecto `urban-pulse-<modo>`. El de integración se llama `urban-pulse-integration-v1` para separar los datos de la V1 consolidada. Detén el modo anterior antes de cambiar porque comparten puertos. Usa `-Build` para reconstruir las imágenes.

**Cada arranque de `dev` o `backend` descarta los datos locales de ese modo.** Se crean volúmenes separados para PostGIS, PostgreSQL de auditoría y RabbitMQ y se carga el juego de ejemplo. Las cachés de dependencias se conservan. Los modos manuales `audit` e `integration` mantienen sus propios volúmenes entre arranques.

```powershell
./scripts/run.ps1 -Mode backend -Action config
./scripts/run.ps1 -Mode backend -Action status
./scripts/run.ps1 -Mode backend -Action logs
./scripts/run.ps1 -Mode backend -Action stop
```

`config` comprueba la configuración sin imprimir secretos. `status` incluye los contenedores finalizados y `logs` sigue los registros. Solo `up`, la acción predeterminada, arranca los servicios.

## Pruebas

| Comando | Alcance |
| --- | --- |
| `./scripts/test.ps1 -Docker` | Ambos módulos con Maven y Java en Docker. Ejecuta las unitarias, integración y Javadoc |
| `./scripts/test.ps1` | Las mismas comprobaciones con Maven y Java instalados en el equipo, como en CI |
| `./scripts/test.ps1 -Target backend -Unit` | Solo las unitarias del dominio |
| `./scripts/test.ps1 -Target audit -Integration` | Ciclo Maven `verify` con integración, incluidas las unitarias, sin Javadoc |
| `./scripts/test.ps1 -Target tools` | Utilidades Node y Python |
| `./scripts/test.ps1 -Target independent` | Auditoría con el doble de identidad |
| `./scripts/test.ps1 -Target e2e` | Integración real entre servicios. Admite `-Seed` |
| `./scripts/k6.ps1 -Suite smoke` | Lecturas y una escritura en un laboratorio aislado |
| `./scripts/k6.ps1 -Scenario citizen,map` | Solo los escenarios seleccionados |

`-Docker` se combina con las opciones de pruebas Java. Monta en lectura las fuentes, el POM y los datos de prueba. Compila dentro del contenedor y copia los informes de Surefire y Failsafe a `target/` del módulo. La caché Maven tiene un volumen propio. Las pruebas de integración necesitan acceso al socket de Docker para crear contenedores con Testcontainers. Usa esta opción solo con código de confianza y un motor local.

`-Unit` e `-Integration` admiten `-Target backend`, `audit` o `all`. Por ejemplo, `./scripts/test.ps1 -Target backend -Integration` usa el perfil `postgres-it` con Testcontainers. Las pruebas automáticas preparan su propio entorno, sin un arranque previo con `run.ps1`. Consulta los [requisitos del backend](../backend/README.md) y las [baterías de k6](../k6/README.md).

## Contratos y documentación

| Comando | Resultado |
| --- | --- |
| `./scripts/openapi.ps1` | Genera `docs/api/openapi.yaml` y `docs/api/openapi.html` |
| `./scripts/openapi.ps1 -Validate` | Valida las fuentes, genera y valida el YAML público y comprueba ejemplos y contratos |
| `./scripts/events.ps1 -Generate` | Sincroniza los esquemas v1 y v2 de RabbitMQ y las clases del productor |
| `./scripts/events.ps1 -Check` | Comprueba la sincronización de eventos sin modificar los contratos |
| `./scripts/diagrams.ps1` | Genera los SVG con Mermaid CLI. Admite `-Group c4`, `relational`, `classes`, `audit` o `system` |

La generación de eventos y OpenAPI utiliza Node 24 y las dependencias de `tools/openapi`. Si falta el paquete requerido, el comando instala las versiones del lockfile con `npm ci`.

Los comandos públicos viven en este directorio. `lib/` contiene funciones PowerShell compartidas. [Contratos](../tools/contracts/), [OpenAPI](../tools/openapi/) e [integración](../tools/integration/) contienen las utilidades que usan varios módulos. [RabbitMQ](../tools/rabbitmq/) reúne las herramientas de publicación y cuarentena. Los escenarios están en [k6](../k6/).
