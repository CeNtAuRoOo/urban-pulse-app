# Backend municipal de UrbanPulse

El [monolito modular](../docs/architecture.md) ejecuta las órdenes de negocio y conserva sus acontecimientos en la Outbox. [Auditoría](../audit-service/README.md) ofrece el historial por reporte y las consultas generales. El dominio autoriza a [contexto](../urban-context-service/README.md) en `GET /internal/v1/context-access/me` con una clave separada de auditoría. La [guía REST](../docs/api/README.md) indica qué servicio recibe cada petición. Para ejecutar la aplicación con datos de desarrollo, seguir [configuración y arranque](../docs/development.md). Para instalar en una base vacía consulta [Flyway y despliegue](../docs/deployment.md).

El arranque local se hace desde la raíz con `./scripts/run.ps1 -Mode backend -Build`. Compose usa [Dockerfile.dev](Dockerfile.dev) y el archivo privado `backend/.env.development`. [Dockerfile](Dockerfile) empaqueta el JAR en una imagen de ejecución independiente que también se utiliza en los ensayos de integración.

## Diagnóstico del dominio

Spring Boot integra Actuator, Micrometer y `micrometer-registry-prometheus` con las versiones del [POM](pom.xml). La consola de Logback usa el JSON Logstash de Spring Boot. `BACKEND_LOG_LEVEL` controla el código propio en ejecución directa. El nivel habitual es INFO. Para inspeccionar una petición en integración usa `./scripts/run.ps1 -Mode integration -Build -Seed -Observability -LogLevel DEBUG` y `./scripts/run.ps1 -Mode integration -Action logs -Service backend -NoFollow`. Vuelve a `-LogLevel INFO` al terminar.

El [panel Java](http://127.0.0.1:3000/d/up-java) muestra el tráfico por plantilla, los percentiles HTTP por servicio y tiempos internos de mapa, candidatos, correo, saneamiento y almacenamiento. El [panel Outbox](http://127.0.0.1:3000/d/up-events) separa configuración, reservas, fallos de transporte y actualización local tras el ACK. `OUTBOX_METRICS_DELAY_MS` configura la espera entre muestras. La consulta no se ejecuta por cada petición de métricas. Si ves `PHOTO_COMMIT_UNKNOWN` conserva el objeto hasta conciliar la base. [Series y limitaciones](../docs/observability.md#referencia-de-indicadores) · [Seguridad de la exportación](../docs/observability.md#puertos-credenciales-y-retención).

## Consultas municipales

El módulo `incidents` expone `GET /api/v1/analytics/statistics` y `GET /api/v1/analytics/incidents`. Comparte con Mapas el ámbito `operational` y los filtros de [DD-007](../docs/design-docs/DD-007-dashboard-municipal.md). Las pruebas de [procesamiento](src/test/java/es/grupo18/urbanpulse/processing/ProcessingPostgresIT.java) contrastan los conjuntos en PostgreSQL. [ADR-022](../docs/adr/ADR-022-analitica-operativa.md) explica la elección de Caffeine y su invalidación tras commit. La consulta genera un DTO inmutable y acotado, sin migración nueva.

Para explorar las API públicas ejecuta `./scripts/openapi.ps1 -Swagger` desde la raíz. Para medir el cálculo ejecuta `./scripts/k6.ps1 -Suite dashboard -Observability` en un equipo con Docker disponible. El [panel de consultas](../docs/observability.md#caché-del-panel-municipal) separa acceso a caché y carga SQL.

## Comprobaciones locales desde la raíz

Los pasos siguientes reproducen las comprobaciones de backend de [CI](../.github/workflows/ci.yml) y [Audit Service](../.github/workflows/audit-service.yml). Se ejecutan desde la raíz del repositorio en un entorno limpio, sin exportar las variables de aplicación de otros entornos ni cargar archivos privados. Verificar el resultado de cada comando antes de continuar.

| Herramienta | Uso |
| --- | --- |
| Java 25 y Maven 3.9 en Docker o en el equipo | Compilación, Surefire, Failsafe y Javadoc. El proyecto no incluye wrapper |
| Docker local para Linux y Compose v2 | Testcontainers, pruebas del binario k6 y ensayos con imágenes. Sin `DOCKER_HOST` remoto. Comprobar el contexto Docker |
| Node 24.22.3 y npm 11.19.1 | Referencia de CI para [OpenAPI](../tools/openapi/README.md). El lockfile fija Redocly. Los scripts de auditoría usan Node 24 |
| Python 3 con `venv` (comprobado con 3.13), Pika 1.3.2 y PowerShell 7 | Pruebas de herramientas de cuarentena y verificador independiente |
| k6 1.4.2 (imagen de CI) o 2.4.0 en PATH | Solo se necesita binario local para la batería HTTP. No hace falta para las pruebas de Node |

### 1. Java y bases desechables

```powershell
./scripts/test.ps1 -Docker -Target backend
./scripts/test.ps1 -Docker -Target audit
```

Para ejecutar ambos módulos en tu Docker local usa `./scripts/test.ps1 -Docker`. El script compila en el contenedor y utiliza el socket de Docker para Testcontainers durante `verify`. Solo comparte con el equipo los informes de pruebas de cada módulo. En CI se omite `-Docker` porque el runner ya tiene Java y Maven.

El primer comando activa `postgres-it` y el segundo `integration`. Ambos ejecutan `clean verify` y Javadoc con doclint. Para limitar el alcance usa `-Unit` o `-Integration`. Este último ejecuta `verify` con el perfil correspondiente, incluidas las unitarias. Las pruebas crean sus contenedores con Testcontainers. Revisa omisiones y recuentos en `target/surefire-reports` y `target/failsafe-reports` de cada módulo.

### 2. Contratos y herramientas

```powershell
./scripts/openapi.ps1 -Validate
./scripts/events.ps1 -Check
./scripts/k6.ps1 -Suite offline
./scripts/k6.ps1 -Suite binary
```

La validación de [OpenAPI](../tools/openapi/README.md) genera los bundles de dominio y auditoría y los valida junto con las cuatro fuentes. La comprobación de eventos cubre los dos esquemas y las clases compartidas. Las dos baterías de k6 usan respuestas sintéticas. Para tráfico real consulta [k6](../k6/README.md).

### 3. Python y modelo Compose

Prepara el entorno Python una vez. En Linux usa `python3` si es necesario.

```powershell
python -m venv tools/rabbitmq/.venv
$py = if ($IsWindows) { 'tools/rabbitmq/.venv/Scripts/python.exe' } else { 'tools/rabbitmq/.venv/bin/python' }
& $py -m pip install -r tools/rabbitmq/requirements.txt
./scripts/test.ps1 -Target tools
./scripts/test.ps1 -Target context -Docker
./scripts/run.ps1 -Mode audit -Action config
./scripts/run.ps1 -Mode integration -Seed -Web -Action config
```

`test.ps1` detecta el entorno anterior. Para usar otro intérprete con Pika pasa `-Python`. La acción `config` comprueba el modelo de Compose sin arrancar contenedores. Para `dev` y `backend` consulta la [configuración local](../docs/development.md). La CI prepara los archivos de desarrollo a partir de los datos sintéticos de `scripts/env/`.

### 4. Imágenes, arranque y recuperación

```powershell
./scripts/test.ps1 -Target independent
./scripts/test.ps1 -Target e2e
```

La [prueba independiente](../audit-service/README.md) requiere los puertos de auditoría libres. El [ensayo integrado](../docs/testing.md#verificación-automática) crea otro proyecto con puertos HTTP aleatorios. Para comprobar también dos cargas de datos y su conciliación usa `./scripts/test.ps1 -Target e2e -Seed`. Cada ensayo prepara y retira sus propios recursos.

## Pruebas externas excluidas

Los siguientes perfiles manuales del dominio permanecen fuera del ciclo anterior. Cada uno exige su propia autorización. No interpretar una prueba omitida por falta de condiciones como una validación del proveedor.

| Perfil de Failsafe | Opt-in y destino | Operaciones |
| --- | --- | --- |
| `neon-connectivity` | `NEON_CONNECTIVITY_TEST_AUTHORIZED=true`, `NEON_TEST_JDBC_URL`, `NEON_TEST_DB_USER`, `NEON_TEST_DB_PASSWORD` y configuración S3 | `NeonConnectivityIT` comprueba `urban-pulse` y el usuario con una consulta de solo lectura y hace HeadBucket. Sin Flyway ni DDL de Hibernate |
| `neon-storage` | `NEON_STORAGE_TEST_AUTHORIZED=true` y configuración S3 | `NeonAttachmentStorageIT` usa PostgreSQL local desechable y escribe, lee y elimina una clave temporal del proveedor. Exige 404 y `NoSuchKey` al terminar |

En ambos casos se exige `NEON_TEST_ENVIRONMENT=disposable`, endpoint HTTPS en `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` y `STORAGE_BUCKET`. El responsable debe comprobar la cuenta, el aislamiento de la base y del bucket y la autorización antes de configurar el perfil y ejecutar `verify`. El marcador de entorno por sí solo no certifica el destino. Usar material efímero fuera del repositorio.
