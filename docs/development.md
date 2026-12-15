# Desarrollo local

## 1. Configuración privada

Se necesita Docker Desktop o Engine con Docker Compose compatible con `volume.subpath` y `service_completed_successfully`. Se verificó con Engine 29.9.2 y Compose 5.6.1. El arranque habitual usa [compose.yaml](../compose.yaml), proyecto `urban-pulse-app`. Docker compila y ejecuta el backend y Expo con los montajes de código y las cachés habituales. No hace falta construir un JAR en el host.

Copiar las plantillas **solo si no existen los archivos privados**. Desde la raíz, en PowerShell:

```powershell
if (!(Test-Path .env)) { Copy-Item audit-service/.env.example .env }
if (!(Test-Path backend/.env.development)) { Copy-Item backend/.env.example backend/.env.development }
if (!(Test-Path frontend/.env)) { Copy-Item frontend/.env.example frontend/.env }
```

Completar los valores antes de arrancar. El `.env` de la raíz aporta las variables de interpolación de Compose. Si ya existe, integrar las variables necesarias sin sobrescribirlo. No copiar `.env.integration.example` al backend ni sustituir sus claves JWT, SMTP o almacenamiento. `backend/.env.production` pertenece al futuro despliegue y Compose no lo carga; sus marcadores `#####` se completarán al preparar producción.

| Archivo                                   | Configuración                                                                                                |
| ----------------------------------------- | ------------------------------------------------------------------------------------------------------------ |
| `.env` en la raíz | Copia local de [audit-service/.env.example](../audit-service/.env.example) para credenciales de auditoría, RabbitMQ, CORS y delegación. Excluido de Git. |
| `backend/.env.example`                    | Plantilla versionada de nombres y comentarios para ambos entornos; no contiene secretos.                     |
| `backend/.env.development`                | JDBC local, Neon Object Storage de desarrollo, JWT/HMAC, CORS y Mailpit. Privado, cargado por Compose.       |
| `backend/.env.production`                 | Neon PostgreSQL, Object Storage y SMTP productivos, con sus secretos propios. Privado, fuera de Compose.     |
| `frontend/.env.example` / `frontend/.env` | Plantilla versionada / configuración privada local del cliente. `EXPO_PUBLIC_API_URL=http://localhost:8080` y `EXPO_PUBLIC_AUDIT_API_URL=http://localhost:8081`. |

Compose fija la conexión de dominio al PostGIS local y activa el publicador. Mantiene el SMTP, las claves de identidad y las cinco variables S3 de `backend/.env.development`. La conexión y las credenciales de almacenamiento siguen siendo las del entorno privado de desarrollo. No se monta el almacén inactivo del ensayo integrado.

Los valores de ejemplo son públicos y solo sirven en una máquina local aislada. Para personalizarlos, fijar en la raíz contraseñas distintas para migración, escritura, administrador de RabbitMQ, productor y consumidor, y una `AUDIT_SERVICE_KEY` independiente de al menos 32 caracteres. Hacerlo antes del primer arranque. El bootstrap requiere `AUDIT_DB_USER=audit_writer`. No cambiar las contraseñas de un volumen ya inicializado sin coordinar la rotación con las cuentas existentes. La misma clave técnica se inyecta en ambos servidores. En Compose prevalece sobre la que pudiera existir en `backend/.env.development`.

Las direcciones de contenedor se fijan en Compose, incluido `BACKEND_BASE_URL=http://backend:8080`. La dirección del doble HTTP de la plantilla no se usa en desarrollo habitual. El navegador recibe los orígenes públicos de `frontend/.env` sobre los valores por defecto de su plantilla. Para cambiar el origen web usar `CORS_ALLOWED_ORIGINS` del archivo raíz, aplicado a ambas API.

Configurar `MAIL_HOST=mailpit`, `MAIL_PORT=1025`, `MAIL_SMTP_AUTH=false`, `MAIL_STARTTLS=false`, usuario/contraseña SMTP vacíos y un remitente de desarrollo. `CORS_ALLOWED_ORIGINS=http://localhost:8888` autoriza el origen del navegador. La URL pública del frontend apunta al backend publicado, nunca a `http://backend:8080`; `localhost` y `127.0.0.1` son orígenes distintos.

Generar **tres claves Base64 independientes**, de al menos 32 bytes aleatorios, para `JWT_SECRET`, `EMAIL_VERIFICATION_SECRET` y `STAFF_INVITATION_SECRET`. Ejecutar tres veces y guardar cada resultado únicamente en el archivo privado:

```bash
docker run --rm node:24-bookworm-slim node -e "console.log(require('node:crypto').randomBytes(32).toString('base64'))"
```

Completar también `JWT_ISSUER`. No reutilizar claves de tests ni productivas. Neon Object Storage requiere `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` y `STORAGE_BUCKET` del recurso de desarrollo autorizado. La base SQL local no aísla el bucket: no hacer pruebas mutativas compartidas sin un escenario preparado y autorización. El CI usa dobles S3 y no necesita esas credenciales.

## Arranque habitual

Desde la raíz, después de preparar las variables:

```powershell
docker compose config --quiet
docker compose up --build
```

Para trabajar en segundo plano, usar `docker compose up -d --build`. El backend espera a PostGIS y Mailpit. Puede iniciar y guardar operaciones aunque RabbitMQ o Audit Service estén caídos. El publicador vuelve a intentar la entrega. El historial y el panel dependen de la API de auditoría y pueden mostrar datos atrasados mientras haya pendientes.

El auxiliar `db-seed` espera a Flyway V4 y aplica el [SQL de desarrollo](../backend/dev/database/seed.sql) en una transacción. El marcador `dev_seed_completed` impide cargar dos veces. Expo espera a que termine el seed. La publicación inicial de 11.572 mensajes es asíncrona. Consultar antes de comparar el historial completo.

### Persistencia y reinicio

`dev-data-init` prepara tres directorios de un volumen Docker **por proyecto**. PostGIS monta únicamente `domain`, PostgreSQL de auditoría monta `audit` y RabbitMQ monta `rabbit`. Los procesos no comparten sus directorios de datos. El volumen sustituye al tmpfs anterior. Antes de abandonar un contenedor antiguo en uso, conservar su información temporal si fuera necesaria.

```powershell
docker compose stop
docker compose up -d
```

Detener o recrear un contenedor conserva el estado. Evitar el borrado parcial de directorios, el vaciado de una sola base o la restauración de copias de momentos distintos. El seed usa UUID deterministas y fechas relativas. Para obtener un conjunto limpio sin borrar el anterior, detener la pila y usar `docker compose -p urban-pulse-nuevo up -d --build`. Conservar el mismo `-p` al consultar o detener ese proyecto. Usar proyectos distintos para los dos modos de ensayo y dejar libres los puertos compartidos.

## Comprobar el arranque

```powershell
docker compose ps -a
docker compose logs db-seed rabbit-init
docker compose exec postgres psql -U urbanpulse -d urban-pulse -c "SELECT state, count(*) FROM audit_outbox GROUP BY state"
docker compose exec rabbitmq rabbitmqctl list_queues -p urbanpulse name messages consumers
Invoke-RestMethod http://localhost:8081/actuator/health/ingestion
Invoke-RestMethod http://localhost:8081/actuator/health/queries
docker compose exec postgres psql -U urbanpulse -d urban-pulse -c "SELECT version, success FROM flyway_schema_history"
docker compose exec postgres psql -U urbanpulse -d urban-pulse -c "SELECT status, count(*) FROM incidents GROUP BY status"
```

El seed crea 10.000 reportes asociados por FK a 9.999 incidencias con UUID independientes y deterministas. Un expediente derivado incluye un reporte tardío. En Parques, el técnico vuelve con otro episodio y se incorpora a la Brigada de jardines. Riego de apoyo está vacío. Ocho expedientes del conjunto provincial muestran asignación individual pendiente, aceptación colectiva, ejecución, retirada, sustitución, resolución, cierre y reapertura. Las nueve asignaciones conservan cuatro trabajos activos. El seed prescinde de fotografías técnicas para evitar referencias a objetos inexistentes. Repetirlo conserva esas filas. El cliente y los escenarios k6 de la versión anterior requieren adaptación para el flujo de reportes. Abre el cliente en `http://localhost:8888` e inicia sesión con `demo.citizen@urbanpulse.test` y `demo-password`. También puedes verificar el login en PowerShell sin imprimir el JWT:

```powershell
$login = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/v1/auth/login' -ContentType 'application/json' -Body '{"email":"demo.citizen@urbanpulse.test","password":"demo-password"}'
(Invoke-RestMethod 'http://127.0.0.1:8080/api/v1/users/me' -Headers @{Authorization="Bearer $($login.accessToken)"}).email
Remove-Variable login
```

Mailpit recibe SMTP en el puerto 1025 y muestra los correos en `http://localhost:9999`. Las cuentas de pruebas de frontend mantienen sus UUID y sus pertenencias. Los expedientes de referencia de rendimiento se describen en [fixtures k6](../k6/fixtures/README.md).

## Auditoría en desarrollo y modos de ensayo

Acceder a Auditoría con `demo.auditor@urbanpulse.test` o `demo.admin@urbanpulse.test`, contraseña local `demo-password`. La API pública de auditoría escucha en 8081, su base en 5433 y RabbitMQ en 5673 con consola en 15673. Los puertos se enlazan a loopback. El aprovisionador crea las colas v1, v2 y de mensajes fallidos. La firma JWT permanece en el backend.

El [modo independiente](../compose.audit.yaml) usa un doble HTTP y el [ensayo integrado](../compose.audit-integration.yaml) usa un JAR y almacenamiento inactivo. Los [comandos y límites de ambos](../audit-service/docs/integration.md) se mantienen para pruebas específicas. No son necesarios para el arranque habitual.

## Verificación del backend

Desde la raíz, con Java 25, Maven y Docker para las IT:

```sh
mvn -f backend/pom.xml clean test
mvn -f backend/pom.xml clean verify -Ppostgres-it
mvn -f backend/pom.xml javadoc:javadoc -Ddoclint=all
docker compose config --quiet
```

Surefire ejecuta unitarias y MVC. Failsafe incluye las suites explícitas del [POM](../backend/pom.xml) contra PostGIS efímero, con dobles S3. Mapas comprueba visibilidad, JSON por HTTP, límites, filtros e invocaciones por celda con 1.000, 10.000 y 50.000 incidencias sintéticas. El perfil de almacenamiento real requiere autorización separada y credenciales del entorno de pruebas.

El 27/11/2026, la verificación local de la separación entre Report e Incident completó 225 pruebas de Surefire y 204 de Failsafe, sin fallos, errores ni omisiones. Se verificaron la instalación y la segunda ejecución de Flyway, dos ejecuciones del seed de 10.000 reportes, las carreras de corrección y revisión, la revocación de permisos y la política de precisión del mapa. La fuente OpenAPI y su bundle validaron con avisos de licencia y servidor local. En esa primera etapa el contrato publicaba 49 operaciones.

### Verificación de duplicados y derivación

El 28/11/2026 se cerró la regresión de la etapa 2 con 450 pruebas aprobadas, cero fallos, errores u omisiones. Los informes XML registran 225 pruebas en 35 suites Surefire y 225 en las 16 suites Failsafe declaradas en el perfil postgres-it. La primera ejecución de cierre se interrumpió después de completar 14 suites Failsafe. Las dos restantes se ejecutaron sobre la misma copia local con el siguiente comando desde el directorio del backend. Las 52 pruebas de esa reanudación están incluidas en el total.

```sh
mvn -B -ntp test-compile failsafe:integration-test failsafe:verify -Ppostgres-it "-Dit.test=ReportPostgresIT,UrbanAssetControllerIT" javadoc:javadoc -Ddoclint=all
```

Javadoc terminó correctamente con 100 avisos de documentación. En una ejecución intermedia simultánea, la prueba cartográfica de 50.000 incidencias excedió el umbral de cinco segundos por 58 ms. En la regresión de cierre pasó con el mismo umbral.

Al cerrar duplicados y derivación, el contrato 0.9.0 publicaba 55 operaciones. Las rutas de los controladores coincidían con la fuente modular en método HTTP y patrón de ruta. Redocly validó la fuente y el bundle con dos avisos por documento, relativos a la licencia y a la URL de desarrollo. La configuración Compose y las referencias entre nodos de los diagramas editables también se validaron.

Las pruebas PostgreSQL incluyen el límite inclusivo de 250 m, antimeridiano, polos, tope de veinte destinos, respaldo saturado y timeout de cinco segundos. La prueba espacial de duplicados incorpora 10.000 incidencias lejanas además de las observaciones de frontera. Las pruebas de tramitación comprueban el rollback de la reasociación y de la derivación, el traslado durante una subida de foto, los conflictos de interés y la pérdida de acceso por transferencia o baja de la pertenencia. El almacenamiento de las fotos en estas pruebas utiliza un doble local.

Los comandos de verificación se ejecutaron sobre una copia local del backend con Java 25, Maven 3.9.12 y Docker. PostgreSQL 18.6 con PostGIS se creó y descartó con Testcontainers.

```sh
mvn -B -ntp -f backend/pom.xml clean verify -Ppostgres-it javadoc:javadoc -Ddoclint=all
docker compose config --quiet
```

Para el contrato se ejecutaron los scripts de generación y validación desde tools/openapi con Node 24.22.3 y npm 11.19.1. La validación dirigida de duplicados y tramitación completó 8 pruebas de Surefire y 43 de Failsafe. Al ampliar las pruebas, se actualizaron dos preparaciones de esquema para incluir las FK nuevas y se corrigió la expectativa HTTP para campos desconocidos a 422 UNKNOWN_PROPERTY.

Los comandos de generación están en [API](api/README.md). La documentación de [k6](../k6/README.md) describe los escenarios en línea del contrato anterior. La [CI](../.github/workflows/ci.yml) ejecuta también tests, comprobación de tipos, lint y exportación web del frontend.

## Comprobaciones de la API 0.9.0

La [CI del proyecto](../.github/workflows/ci.yml) define los cuatro trabajos. Los siguientes comandos reproducen sus pasos de validación desde la raíz. Los archivos de entorno de Compose se preparan en una copia descartable para preservar cualquier configuración local.

```sh
(cd backend && mvn -B -ntp clean verify -Ppostgres-it && mvn -B -ntp javadoc:javadoc -Ddoclint=all)

(cd frontend && export CI=true EXPO_NO_TELEMETRY=1 EXPO_PUBLIC_API_URL=http://localhost:8080 && npm ci && npm test && npx tsc --noEmit && npm run lint && npx expo export --platform web)

(cd tools/openapi && npm ci)
npm --prefix tools/openapi run check
cp audit-service/.env.example .env
cp backend/.env.example backend/.env.development
cp frontend/.env.example frontend/.env
docker compose config --quiet

git ls-files -z -- 'k6/*.js' 'k6/*.mjs' | xargs -0 -r -n 1 node --check
node --experimental-vm-modules --test k6/tests/offline.test.mjs
```

La comprobación HTTP del 28/11/2026 utilizó el seed local de 10.000 reportes y 9.999 expedientes operativos. El contrato validó 27 respuestas de éxito con la cabecera `Cache-Control: no-store`, incluidas la respuesta de información con identidad redactada, la primera derivación con departamento de origen nulo y la ausencia de revisión inicial. El coordinador recibió 403 al solicitar el historial interno de derivaciones y 404 al solicitar un reporte pendiente ajeno. El contrato incluye ejemplos de esas proyecciones y del marcador exacto que ve un informante validado sin permiso de detalle municipal.

Los planes de PostgreSQL para el viewport provincial utilizaron el índice espacial de ubicación operativa. En la consulta por ámbito intervinieron además los índices de pertenencia y de reportes por expediente, estado y titular. La consulta de candidatos empleó los dos índices de posición de duplicados y aplicó el límite de veinte en SQL. Las pruebas de Mapas conservan los volúmenes de 1.000, 10.000 y 50.000 expedientes. Los tiempos de esta base local no expresan un objetivo de producción.

### Integración inicial del 28/11/2026

| Trabajo             | Resultado observado                                                                                                                                                                                                                                                                                                                      |
| ------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Backend             | Temurin 25.0.4.1 y Maven 3.9.12. Surefire registró 225 pruebas en 35 suites. Failsafe registró 226 en las 16 suites del perfil. Los XML muestran cero fallos, errores, omisiones y reintentos. Flyway instaló V1 y validó su segunda ejecución. El seed se aplicó dos veces a una base descartable con PostgreSQL 18.6 y PostGIS 3.6.4.  |
| Javadoc del backend | Doclint terminó correctamente. Emitió 100 avisos, el mismo máximo registrado en la etapa anterior. Entre ellos aparecen constructores predeterminados, descripciones ausentes y etiquetas incompletas.                                                                                                                                   |
| Frontend            | Node 24.22.3 y npm 11.19.1. Pasaron instalación, 17 pruebas, tipos, lint y exportación web. La instalación informó de seis avisos de seguridad de dependencias, tres moderados y tres altos. La adaptación de los flujos al nuevo contrato está registrada en [pendientes](pending.md#adaptaciones-aprobadas).                           |
| OpenAPI y Compose   | Redocly CLI 2.16.0 validó el modular y el bundle con dos avisos por documento, uno de licencia y otro por el servidor local. La segunda generación reprodujo byte a byte YAML y HTML. Se resolvieron 1.086 referencias en 38 fuentes YAML y validaron ocho ejemplos de operación. Compose 5.7.0 aceptó la configuración de los ejemplos. |
| k6 offline          | Pasaron la comprobación sintáctica de los JavaScript versionados y las 79 pruebas offline con Node 24.22.3. Los escenarios en línea dependen de la adaptación del cliente de pruebas.                                                                                                                                                    |

### Revisión correctiva de fechas, historiales y documentación

Las tres regresiones se ejecutaron primero sobre el backend anterior con PostgreSQL y MockMvc. El PATCH posterior a una reasociación devolvió 500 con una ETag vigente. La segunda corrección con el reloj atrasado no avanzó la fecha individual. En el tercer caso, la revisión quedó un microsegundo antes de la última reclasificación del expediente.

Se usaron estos comandos desde el directorio del backend para reproducir los fallos y verificar la corrección con las suites de Reportes, Duplicados, Tramitación y Evidencias.

```sh
mvn -B -ntp test-compile failsafe:integration-test failsafe:verify -Ppostgres-it '-Dit.test=ProcessingPostgresIT#patchAfterReassociationWithFrozenClock+successiveCorrectionsWithRewoundClock+reviewAfterCategoryOnlyPatchWithFrozenClock'
mvn -B -ntp test '-Dtest=ReportTest,ReportServiceTest,DuplicateScorerTest,ProcessingDomainTest' failsafe:integration-test failsafe:verify -Ppostgres-it '-Dit.test=ProcessingPostgresIT,ReportPostgresIT,DuplicatePostgresIT,AttachmentServicePostgresIT'
```

La selección corregida completó 15 pruebas unitarias y 87 de integración. El PATCH devolvió 200 y la lectura posterior reprodujo el cuerpo y la ETag. Los casos comprueban la asociación y la ubicación operativa conservadas, la ETag obsoleta, la corrección sin cambios y el orden de reclasificación, revisión, respuesta y rechazo con el mismo reloj.

Para comparar Javadoc se ejecutó `mvn -B -ntp compile javadoc:javadoc -Ddoclint=all` con la opción de Javadoc `-Xmaxwarns 10000` en copias temporales. La base `9d017329` produjo 175 avisos. El árbol recibido produjo 105, de los que 22 eran específicos de la entrega. El resultado corregido produjo 83. Cada uno coincide con un aviso de la base por archivo, diagnóstico y declaración. Son 44 avisos de constructores implícitos, 26 de comentarios ausentes y 13 de descripciones principales ausentes.

Los cuatro trabajos equivalentes al workflow local completaron los comandos de la sección anterior con Java 25.0.4.1, Maven 3.9.12, Node 24.22.3 y npm 11.19.1.

| Trabajo           | Resultado de la revisión correctiva                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ----------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Backend           | 455 pruebas aprobadas. Los XML registran 226 unitarias/MVC en 35 suites y 229 de integración en las 16 suites del perfil PostgreSQL/PostGIS. Cero fallos, errores, omisiones o reintentos. Incluye V1 desde cero, la segunda ejecución de Flyway, el seed aplicado dos veces, las compensaciones S3 con doble local y Mapas con 1.000, 10.000 y 50.000 expedientes. Javadoc completó doclint con los 83 avisos descritos arriba.                                                   |
| Frontend          | Pasaron instalación, 17 pruebas, comprobación de tipos, lint y exportación web. npm informó de tres vulnerabilidades moderadas y tres altas en dependencias.                                                                                                                                                                                                                                                                                                                       |
| OpenAPI y Compose | Redocly 2.16.0 detectó una discrepancia en los artefactos derivados recibidos. La regeneración desde el modular 0.9.0 reprodujo YAML y HTML en la comprobación independiente. Las 55 operaciones publicadas coinciden con los controladores, con 36 futuras fuera del bundle. Se conservan los dos avisos de licencia y URL local por documento. npm informó de once vulnerabilidades moderadas y tres altas en las herramientas. Compose validó la configuración de los ejemplos. |
| k6 offline        | Pasaron la comprobación de sintaxis y las 79 pruebas offline.                                                                                                                                                                                                                                                                                                                                                                                                                      |

Estos resultados del backend corresponden al cierre del contrato 0.9.0. La verificación utiliza PostgreSQL/PostGIS descartable y almacenamiento simulado. Los recorridos en línea de Expo y k6 sobre el contrato nuevo pertenecen a las adaptaciones aprobadas en el [registro de pendientes](pending.md#adaptaciones-aprobadas).

## Qué comprueban las pruebas de tramitación

ProcessingMigrationPostgresIT contrasta filas, versiones, fechas y geografía al volver a ejecutar Flyway sobre la V1 ya poblada. DevelopmentSeedPostgresIT ejecuta dos veces el SQL de desarrollo y compara la población, los destinatarios y el historial. ProcessingPostgresIT ejercita órdenes concurrentes sobre PostgreSQL, la reversión de transacciones, permisos y respuestas HTTP. Para las transferencias de fotografías se sustituye el almacén por un doble local.

MapPerformancePostgresIT comprueba cardinalidades y planes con datos sintéticos. El tiempo que indica EXPLAIN ANALYZE corresponde a la consulta en esa base. Para fijar un SLO de servicio se necesita medir la operación completa, con volumen, percentiles, periodo y tasa de errores acordados. Las pruebas offline de k6 comprueban los scripts, mientras que la compatibilidad de los escenarios en línea requiere adaptar el cliente al contrato de reportes.

## Verificación de auditoría

Consultar los [ensayos de arranque, caída y recuperación](../audit-service/docs/verification-integration.md) y el [procedimiento de archivo](../audit-service/docs/integration.md) si se reutiliza una base con auditoría anterior a V4. No editar V1 ni activar la confirmación de archivo por defecto.
