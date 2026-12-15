# Verificación de la integración de auditoría

15/12/2026 · rama `feature/audit-service-integration` · base `3a7119d85fe6779dbee0abe6a583ecc6ae6ecede`. Estado del árbol de trabajo antes de revisión humana. DD-009 continúa en borrador. [Guía de arranque](integration.md) · [Cobertura por acción](integration-coverage.md) · [Registro de trabajo](integration-progress.md) · [Primera entrega](verification.md).

**Resultado del cierre.** La última verificación completa del backend desde la raíz terminó con BUILD SUCCESS en 7 min 38 s. Los informes XML de ambos servicios confirman 563 pruebas correctas. También pasaron 19 pruebas de frontend y 82 de k6 offline. Se verificaron la recuperación de las dos versiones, la equivalencia del historial y la entrega de los 11 572 UUID del seed. El control de diferencias de OpenAPI sigue devolviendo 1 en el árbol sin confirmar.

## Verificación posterior del Compose habitual · 15/12/2026

**Alcance.** Se integró la auditoría en el arranque de desarrollo. Se conservaron los Dockerfile de desarrollo, las fuentes montadas, Fast Refresh de Expo, Maven, Mailpit y el seed. La configuración de evidencias sigue viniendo de `backend/.env.development`. Esta comprobación se limita a la integración de entornos. Las cifras de Maven de la segunda entrega corresponden a su verificación anterior.

### Arranque normal

Con backend y frontend preparados según la [guía de desarrollo](../../docs/development.md), ejecutar desde la raíz en PowerShell:

```powershell
if (!(Test-Path .env)) { Copy-Item audit-service/.env.example .env }
docker compose config --quiet
docker compose up --build
```

El [procedimiento de integración](integration.md) describe la variante en segundo plano, el diagnóstico de pendientes y la conservación del volumen. Antes de cambiar de proyecto hay que detener el anterior para liberar sus puertos.

### Ensayo local aislado

Se utilizó una copia de las fuentes sin los archivos privados del usuario, con claves sintéticas de la plantilla del ensayo integrado y un proyecto de Docker nuevo. Para repetirlo, trabajar en una copia descartable desde su raíz, con los mismos archivos Compose y las fuentes de los tres servicios. Requiere Node para el cliente de prueba. Los archivos temporales se preparan solo si no existen.

```powershell
if ((Test-Path .env) -or (Test-Path backend/.env.development) -or (Test-Path frontend/.env)) {
    throw 'Usar una copia de prueba sin configuración privada'
}
Copy-Item audit-service/.env.example .env
$keys = Get-Content audit-service/.env.integration.example | Where-Object {
    $_ -match '^(JWT_SECRET|EMAIL_VERIFICATION_SECRET|STAFF_INVITATION_SECRET)='
}
$keys + @(
    'JWT_ISSUER=urbanpulse-local', 'MAIL_HOST=mailpit', 'MAIL_PORT=1025',
    'MAIL_SMTP_AUTH=false', 'MAIL_STARTTLS=false', 'MAIL_USERNAME=', 'MAIL_PASSWORD=',
    'MAIL_FROM=no-reply@urbanpulse.test', 'AWS_ENDPOINT_URL_S3=http://127.0.0.1:9',
    'AWS_REGION=eu-central-1', 'AWS_ACCESS_KEY_ID=unused-local',
    'AWS_SECRET_ACCESS_KEY=unused-local', 'STORAGE_BUCKET=unused-test-bucket'
) | Set-Content backend/.env.development -Encoding ascii
'EXPO_PUBLIC_API_URL=http://localhost:8080' | Set-Content frontend/.env -Encoding ascii
docker compose -p up-audit-check-dev2215 config --quiet
docker compose -p up-audit-check-dev2215 up -d --build
docker compose -p up-audit-check-dev2215 ps -a
node audit-service/scripts/integration-e2e.mjs up-audit-check-dev2215 --development
```

El parámetro `--development` selecciona compose.yaml y exige el destino S3 inactivo del ensayo, el marcador de carga y los reportes del seed. El cliente espera a la publicación y realiza operaciones reales, con paradas controladas dentro del proyecto indicado. Reservar un nombre nuevo con el prefijo `up-audit-check-` en cada ensayo limpio.

| Comprobación          | Evidencia observada                                                                                                                                                                                                                                      |
| --------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Arranque y repetición | Los tres auxiliares terminaron con código 0. Al repetir el arranque el seed reconoció su marcador. Se entregaron 11.572 mensajes iniciales para 10.000 reportes.                                                                                         |
| RabbitMQ              | Dos consumidores por versión. Alta de reporte durante la caída del broker, dos efectos correlacionados, estado PENDING con reintento y posterior PUBLISHED. Persistencia única en auditoría e historial CREATED para el titular.                         |
| Independencia         | Con Audit Service detenido se creó el segundo reporte. Al reiniciarlo sin backend consumió la entrega. La consulta devolvió 503 y se recuperó al volver el backend.                                                                                      |
| Navegador             | En Chrome contra Metro en localhost:8888, AUDITOR abrió el panel y el detalle. El ciudadano no veía la opción general y consultó el historial del alta en Mis reportes. Las dos API aceptaron el preflight de Authorization desde ese origen con 200.    |
| Variables             | Expo recibió ambas URL incluso con un archivo privado que solo definía la primera. Se compararon las cinco variables S3 de la configuración habitual con sus valores efectivos sin imprimirlos. No hubo subida de fotos ni conexión a un bucket externo. |
| Persistencia          | Se recreó únicamente el contenedor postgres. Cambió el identificador de contenedor y se mantuvo el de su clúster. Se conservaron 10.002 reportes y 11.576 eventos. El resumen de UUID ordenados coincidió en origen y destino antes y después.           |
| Arranque degradado    | Se inició el backend sin RabbitMQ ni Audit Service. El acceso sin token a /api/v1/users/me devolvió 401, con ambos servicios aún detenidos. Al recuperar la pila, ingestion y queries devolvieron 200.                                                   |
| Regresión acotada     | `npm.cmd --prefix frontend test` pasó 19/19. `node --check audit-service/scripts/integration-e2e.mjs` pasó. Se validó Compose por defecto, con archivo explícito, independiente e integrado sin perfiles, con demo, con web y con ambos.                 |

Se repitieron también los otros dos modos, cada uno en un proyecto nuevo. En `up-audit-check-dev2215-alone` pasó `verify-compose.ps1` con el doble HTTP detenido y recuperado. En `up-audit-check-dev2215-jar` pasó `integration-e2e.mjs` sin opciones con el JAR, incluidas las caídas de RabbitMQ, auditoría y backend. Se detuvieron los tres proyectos sin eliminar volúmenes. La preparación de la CI con las tres plantillas en una copia limpia pasó `docker compose config --quiet`.

Se comprobó la persistencia **solo en el proyecto aislado** tras finalizar el cliente E2E. Secuencia de comprobación:

```powershell
docker compose -p up-audit-check-dev2215 exec -T postgres psql -U urbanpulse -d urban-pulse -c "select system_identifier from pg_control_system()"
docker compose -p up-audit-check-dev2215 stop backend audit-service rabbitmq
docker compose -p up-audit-check-dev2215 up --no-deps --force-recreate -d --wait --wait-timeout 120 postgres
docker compose -p up-audit-check-dev2215 exec -T postgres psql -U urbanpulse -d urban-pulse -c "select system_identifier from pg_control_system()"
docker compose -p up-audit-check-dev2215 up -d backend
# Esperar a que GET /api/v1/users/me responda 401 en el puerto 8080
docker compose -p up-audit-check-dev2215 ps
docker compose -p up-audit-check-dev2215 up -d --wait --wait-timeout 200
docker compose -p up-audit-check-dev2215 stop
```

## Alcance y cambios

| Fase         | Resultado de la intervención                                                                                                   | Evidencia y límite                                                                                                                                                       |
| ------------ | ------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Recuperación | Se recuperaron los 6 resultados de Failsafe pendientes, sin fallos, errores ni omisiones.                                      | Seed doble y cinco escenarios de tramitación. Son resultados previos al corte y no se suman a las suites.                                                                |
| Transporte   | Registro y Outbox atómicos, publicación con reserva, confirmación y reintentos, consumo idempotente.                           | Se corrigió ingestion para exigir v1 y v2. La parada individual de cada consumidor provoca 503 sin romper liveness.                                                      |
| Contrato     | v1 sin cambios. v2 añade indicadores cerrados y opcionales para cambios efectivos de catálogo.                                 | Los v2 previos siguen siendo válidos. El contrato tiene 37 acciones, 36 producidas. USER_ROLE_REVOKED queda reservada porque no existe una operación de retirada global. |
| Identidad    | ADMIN y AUDITOR consultan el registro general. La autorización se delega al backend.                                           | AUDITOR por sí solo no concede gestión ni acceso funcional a reportes ajenos. El navegador solo aporta el Bearer.                                                        |
| Historial    | Se verificó la proyección antes de retirar la ruta del backend. Se corrigieron clientes, scripts de regresión, k6 y OpenAPI.   | Ver equivalencia. La consistencia es eventual.                                                                                                                           |
| Corte        | V4 elimina el registro de la base principal. Se retiraron escritores, entidad, repositorios, DTO y la dependencia de limpieza. | Instalación, actualización y conservación de mensajes pendientes ensayadas. No se migraron históricos de instalaciones reales.                                           |
| Frontend     | Se incorporó el origen de auditoría al build web, plantillas y Compose.                                                        | Se verificaron la exportación y el navegador con datos del backend municipal.                                                                                            |
| Operación    | Se conservaron ambos modos de Compose y se corrigió el reenvío desde DLQ por versión.                                          | Broker y PostgreSQL locales. No se probó infraestructura externa.                                                                                                        |

## Entorno y resultados

Windows 11 x64, Java 25.0.5.0.2, Maven 3.9.16, Node 24.18.0, npm 11.16.0, Docker Engine 29.9.2, Compose 5.6.1, PowerShell 7, Pika 1.3.2 y k6 1.4.2. Testcontainers con PostgreSQL 18, PostGIS en el dominio y RabbitMQ en los ensayos de transporte. Entornos efímeros y proyectos de ensayo separados de los volúmenes del usuario.

| Suite                   | Pruebas | Fallos | Errores | Omitidas |
| ----------------------- | ------: | -----: | ------: | -------: |
| Backend, Surefire       |     227 |      0 |       0 |        0 |
| Backend, Failsafe       |     278 |      0 |       0 |        0 |
| Audit Service, Surefire |      24 |      0 |       0 |        0 |
| Audit Service, Failsafe |      34 |      0 |       0 |        0 |
| Frontend, node:test     |      19 |      0 |       0 |        0 |
| k6 offline, node:test   |      82 |      0 |       0 |        0 |

No se suman pruebas focalizadas ni repeticiones. El primer verify completo del backend tras el corte registró 227 unitarias correctas y 278 IT con 2 fallos de tramitación, 2 errores de StaffInvitationPostgresIT y 0 omisiones. La configuración de un espía invocaba el proxy transaccional fuera de transacción y afectaba a la siguiente prueba. Se sustituyó por una restricción temporal que fuerza el rechazo real de la inserción en PostgreSQL y comprueba la reversión de emisión, canje y revocación. Pasaron las 25 IT de invitaciones. Las otras dos pruebas aún pedían el historial al backend. Ahora se comprueban la retirada de la ruta, los motivos públicos, la exclusión de textos internos y la revalidación de capacidades. La proyección visible se comprueba en Audit Service. Las repeticiones intermedias en copias aisladas de Maven no sustituyen al verify final sobre el árbol de trabajo.

## Equivalencia y reglas locales

Antes de retirar el historial se conservaron el contexto, los mensajes y el resultado anterior de [seis casos reales](../src/test/resources/history). La prueba parametrizada AuditServiceIT.matchesLegacyHistoryFromRealOperations reproduce los hechos en orden inverso y consulta páginas de dos elementos. Pasaron 6 de 6 casos, con 33 entradas y 13 tipos públicos. Se contrastan totales, orden, instante, tipo, texto público, actor y detalles. El identificador de un cambio de dominio puede diferir del del mensaje. Los empates se resuelven por UUID en cada modelo.

| Escenario de ProcessingPostgresIT                                | Caso conservado          | Qué acredita                                                                       |
| ---------------------------------------------------------------- | ------------------------ | ---------------------------------------------------------------------------------- |
| successiveCorrectionsWithRewoundClock                            | corrections              | Alta y correcciones con reloj atrasado                                             |
| onlyOriginalReporterRespondsAndMultipleRequestsRemainIndependent | information              | Peticiones y respuestas independientes                                             |
| waitingCanBeRejectedWithoutFabricatingResponse                   | rejection                | Rechazo sin respuesta inventada                                                    |
| routingTransferAndLateReportsFollowCurrentDepartment             | transfer y reassociation | Validación, prioridad, primera derivación única, transferencia y asociación tardía |
| stageThreePublicTracking                                         | work                     | Asignación, retirada, inicio, resolución, reapertura y cierre                      |

Las pruebas del servicio aíslan también associatedAt inclusivo, cambio de asociación durante la lectura, permisos revocados, origen eliminado y redacción de identidad y motivos internos. Se ha preservado una referencia funcional anterior al corte. No se conserva un segundo motor de lectura en ejecución.

La decisión needsArchive considera prioridad, derivaciones, comentarios, transiciones, asignaciones y referencias de otros orígenes archivados. ProcessingPostgresIT cubre eliminación provisional, conservación por prioridad y por comentario, efectos correlacionados, bloqueos y traslados concurrentes. Las asignaciones y transiciones se ejercitan en el ciclo de trabajo junto con sus decisiones previas. No se ha fabricado un expediente imposible para aislar cada rama SQL. El archivo y la limpieza de cuentas son decisiones de dominio independientes de la Outbox y de la disponibilidad de Audit Service. UserRepositoryPostgresIT distingue una referencia histórica local de la mera presencia del UUID en un mensaje. Se conservan selección previa al límite, bloqueo, revalidación e integridad referencial.

**Precaución de migración.** En una base con registros anteriores V4 aborta por defecto. Autorizar el corte tras archivar y verificar implica eliminar esa tabla y sus filas. No existe importación automática ni garantía de consulta de esos datos en el servicio nuevo. Ver el [orden de despliegue](integration.md#migración-y-orden-de-despliegue).

## Pruebas de transporte, recuperación y consulta

- AuditOutboxPostgresIT acredita reversión en ambos sentidos, rechazo de cambios nulos, coincidencia de identificadores, inmutabilidad, reserva concurrente y descarte del confirm de una reserva caducada. AuditPublisherIT separa timeout, NACK, retorno mandatory y ACK enrutable mediante respuestas controladas.
- AuditServiceIT usa PostgreSQL y RabbitMQ para duplicados, conflictos de contenido, versiones inválidas, caída temporal de BD, agotamiento, reentrega tras perder el ACK y reinicio del broker. También cubre privilegios del escritor y de las cuentas técnicas, CORS y revalidación de capacidades.
- El modo independiente pasó verify-compose.ps1 con dos consumidores en cada cola, DLQ inicialmente vacía, permisos 200/401/403/404, backend-fixture detenido y Audit Service reiniciado. Ingesta y liveness devolvieron 200 mientras las consultas daban 503. Se verificó la fila en PostgreSQL y su lectura tras recuperar el doble HTTP.
- En la DLQ independiente se depositaron por separado copias de report-created.json y del primer mensaje de work.json con UUIDv7 nuevos. Se ejecutaron inspect y replay-one, comprobando UUID sin cuerpo en la salida, una fila por UUID y DLQ vacía tras cada reenvío. El script reenvía los bytes originales. No se provocó un NACK físico del broker para este script.
- En up-audit-check-close se verificó la ausencia de audit_events en el dominio y el éxito de V4. Con RabbitMQ detenido un POST de reporte confirmó dos hechos bajo un requestId, con actor, instante, UUID y versión correctos, sin copia en destino. Tras restaurar el broker se comprobó la publicación automática y una única copia del evento. ADMIN y AUDITOR leyeron detalle, listado y estadísticas. Los accesos indebidos se rechazaron. El titular obtuvo CREATED.
- En el mismo proyecto se detuvo Audit Service, se creó un segundo reporte y se verificó el envío al broker sin fila en destino. Con el backend detenido se inició el consumidor y apareció una única fila. La lectura protegida devolvió 503 y volvió a 200 con el mismo identificador al recuperar el backend.
- k6 smoke-audit.js contra esos servicios reales ejecutó una iteración, 23/23 comprobaciones y 16 peticiones, 0 fallidas. El ensayo comprueba integración, sin extrapolar rendimiento a carga sostenida.

### Productores por HTTP

Ensayo adicional de esta sesión sobre el mismo proyecto aislado tras el E2E y la revisión del navegador. Se utilizó un cliente Node temporal, sin añadir dependencias al repositorio. Reproducción con las cuentas de prueba y el [contrato municipal](../../docs/api/openapi.yaml), usando un proyecto limpio y nombres únicos.

1. Con ADMIN crear una categoría y un departamento activos mediante POST a /categories y /departments. Emitir una invitación global AUDITOR para un destinatario sintético y revocarla mediante POST sin cuerpo a /staff-invitations/{id}/revocations.
2. En la cuenta de técnico de demostración sin trabajo, enviar PATCH a /users/{id} con active false, true y true de nuevo.
3. Crear un equipo mediante POST a /departments/{id}/teams. Preparar en la base efímera un episodio TECHNICIAN como fixture, con UUIDv7 y fecha actual. Enviar su departmentMembershipId a /departments/{id}/teams/{teamId}/members.
4. Consultar con AUDITOR /audit-events filtrando por resourceId y action y solicitar cada detalle. Se encontró una sola entrada de CATEGORY_CREATED, DEPARTMENT_CREATED, STAFF_INVITATION_REVOKED, USER_DEACTIVATED, USER_ACTIVATED, TEAM_CREATED y TEAM_MEMBERSHIP_STARTED por recurso y acción. Se verificaron el recurso, ADMIN como actor, requestId y ausencia del correo de ensayo. El último PATCH idéntico no duplicó la activación. La preparación del episodio no se contabiliza como operación auditada.

## Seed y entrega masiva

El perfil demo de up-audit-check-seed15 completó la carga de desarrollo en una base vacía. La segunda ejecución observó el marcador previo y no volvió a insertar. Para 10 000 reportes se produjeron 11 572 mensajes en 11 acciones. Se esperó a la publicación asíncrona antes de contrastar las dos bases por separado. Los 11 572 mensajes estaban en PUBLISHED, sin códigos de fallo. Se compararon uno a uno los UUID ordenados de audit_outbox y audit_events. Los dos conjuntos contenían 11 572 identificadores distintos, sin diferencias. Las colas v1, v2 y DLQ quedaron sin mensajes listos ni pendientes de ACK. Había dos consumidores por versión.

DevelopmentSeedPostgresIT ejecuta dos veces el seed, verifica el rol AUDITOR, los identificadores, las referencias de dominio y la correspondencia de fechas, y decodifica cada payload con las reglas compartidas de v2. La reproyección de datos anteriores de producción queda fuera de este ensayo.

## Web, contratos y documentación generada

- TypeScript, lint y exportación web terminaron con código 0. En Chrome con la exportación final y las dos API reales se revisó el panel a 360, 390, 768 y 1440 px, sin desbordamientos detectados en el recorrido. Con AUDITOR se abrió el detalle y se filtró REPORT_CREATED. Con ADMIN se comprobó foco por teclado y un filtro sin resultados. El ciudadano no vio el acceso general. Se abortó específicamente la solicitud de historial en el navegador, se mantuvo el detalle y funcionó el reintento real. No se ha certificado WCAG, lector de pantalla ni dispositivo físico.
- En una imagen web de prueba se fijó https://audit.urbanpulse.test como origen público sin el fallback de desarrollo ni AUDIT_SERVICE_KEY. Expo/React Native Web conserva el stack del proyecto. npm ci informó de 9 vulnerabilidades en frontend (4 moderadas, 4 altas y 1 crítica). No se realizaron actualizaciones automáticas.
- Se corrigió una referencia de esquema de historial durante el traslado. Los OpenAPI público e interno de auditoría pasan Redocly con 4 avisos combinados. Los esquemas v1 y v2 y la copia del contrato del productor superan --check. Javadoc del backend terminó con éxito y 100 avisos.
- La fuente y el bundle OpenAPI del backend validan con 2 avisos cada uno. npm --prefix tools/openapi run check devuelve **1** en la comparación final contra Git porque el contrato modificado cambia openapi.yaml y openapi.html. Las regeneraciones consecutivas dieron los mismos SHA-256. No se desactivó la comparación ni se alteró el índice.

| Artefacto             | SHA-256 observado                                                |
| --------------------- | ---------------------------------------------------------------- |
| docs/api/openapi.yaml | 170e24ff8fe309d015211c844b88fd519d1e36a4b6464767b0a2e91cd69762d1 |
| docs/api/openapi.html | c7520509348d509b2803441291e17005ded4109959339a54de8914d1ae067162 |

Con la publicación del seed completo en curso se repitió la revisión del panel a las cuatro anchuras, la navegación a la segunda página y la apertura de detalle. En 360 px se rechazó el 31 de febrero, se normalizó una acción en minúsculas, se volvió a la página 1, se limpiaron filtros y se recargaron resultados.

## Trazabilidad de DD-009

| Requisito | Implementación                                                     | Evidencia                                                                                                                           | Resultado y estado                                                                                      |
| --------- | ------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| RF-A01    | Productores municipales y transiciones en v2                       | Matriz, ProcessingPostgresIT, AuditOutboxPostgresIT, ensayo HTTP                                                                    | Acreditado para los flujos ensayados. Cobertura no exhaustiva por variante. RF18 global sigue parcial.  |
| RF-A02    | UUID, origen y destino, archivo basado en hechos locales           | archiveAndClassificationAreAtomicAndIndependentOfTheRanking y reassociationPreservesDeletedOriginAndQueriesBothHistoricalReferences | Verificado con archivo y con eliminación del origen provisional.                                        |
| RF-A03    | Proyección y autorización por reporte                              | 6 casos de equivalencia, AuditAccessPostgresIT, AuditServiceIT y navegador                                                          | Verificado con paginación, motivo público, revocación y reasociación. Puede existir retraso de entrega. |
| RF-A04    | Panel, listado, detalle, filtros y estadísticas                    | E2E, Chrome y filtersBeforePaginationAndAggregatesAllRows                                                                           | Verificado para ADMIN y AUDITOR. Sin exportación ni actualización en tiempo real.                       |
| RQ-A01    | Transacción única, reserva, confirmación y deduplicación           | AuditOutboxPostgresIT, AuditPublisherIT, AuditServiceIT y caída del broker                                                          | Verificado ante los fallos ensayados. Entrega al menos una vez, una copia persistida por UUID.          |
| RQ-A02    | Detalle e historial independientes, Outbox sin bloqueo de red      | E2E con broker y servicio detenidos por separado, reintento ciudadano                                                               | Verificado mientras la BD del dominio está disponible y admite escritura.                               |
| RQ-A03    | Roles vigentes, capacidades, revalidación y escritor limitado      | AuditAccessPostgresIT, AuditServiceIT, 403 para OPERATOR y CITIZEN, 404 para AUDITOR ajeno                                          | Verificado para los permisos ensayados. Sin API de escritura de auditoría.                              |
| RQ-A04    | Consumidores independientes de la autorización                     | verify-compose.ps1 y E2E municipal                                                                                                  | Ingesta correcta sin backend, consulta 503 y posterior recuperación.                                    |
| RQ-A05    | Build y migraciones separados, salud, métricas de pendientes y DLQ | Ambas suites, parada individual de listeners y reenvío v1/v2                                                                        | Diagnóstico local comprobado. Observabilidad avanzada y alertas pendientes.                             |
| RC-A01    | Servicio y PostgreSQL propios, UUID y paginación                   | Compose, OpenAPI, pruebas de privilegios y de proyección                                                                            | Verificado en desarrollo. Sin acceso SQL al dominio desde Audit Service.                                |
| RC-A02    | Java, Spring, PostgreSQL, RabbitMQ y Expo en desarrollo            | Ambos modos Compose y k6                                                                                                            | Acreditado en local, sin ensayo cloud.                                                                  |

## Comandos de reproducción

Ejecutar en PowerShell desde la raíz. Los tres modos de Compose publican puertos comunes. Detener el anterior antes de cambiar de modo. Los nombres indican proyectos de prueba aislados. Si ya hay datos, elegir un nombre nuevo con el mismo prefijo y ajustar también la red de k6. La invocación clean verify debe finalizar antes de montar el JAR. Para reconstruirlo por separado se puede usar el comando package de la [guía](integration.md).

```powershell
mvn -B -ntp -f backend/pom.xml clean verify -Ppostgres-it
mvn -B -ntp -f backend/pom.xml javadoc:javadoc '-Ddoclint=all'
mvn -B -ntp -f audit-service/pom.xml clean verify -Pintegration
node audit-service/scripts/generate-event-schema.mjs --check
node audit-service/scripts/generate-event-schema.mjs --v2 --check
node audit-service/scripts/sync-producer-contract.mjs --check
npm.cmd --prefix tools/openapi ci
node tools/openapi/node_modules/@redocly/cli/bin/cli.js lint docs/api/audit-service/openapi.yaml docs/api/audit-internal/openapi.yaml
npm.cmd --prefix tools/openapi run check
Get-FileHash docs/api/openapi.yaml,docs/api/openapi.html -Algorithm SHA256

Push-Location frontend
$env:EXPO_NO_DOTENV='1'
$env:EXPO_PUBLIC_API_URL='http://localhost:8080'
$env:EXPO_PUBLIC_AUDIT_API_URL='http://localhost:8081'
npm.cmd ci
npm.cmd test
npx.cmd tsc --noEmit
npm.cmd run lint
npx.cmd expo export --platform web
Pop-Location
docker build --build-arg EXPO_PUBLIC_API_URL=https://api.urbanpulse.test --build-arg EXPO_PUBLIC_AUDIT_API_URL=https://audit.urbanpulse.test -t up-audit-check-1512-web frontend
Get-ChildItem k6 -Recurse -File -Include *.js,*.mjs | ForEach-Object { node --check $_.FullName; if ($LASTEXITCODE -ne 0) { exit 1 } }
node --experimental-vm-modules --test k6/tests/offline.test.mjs
```

Verificaciones focalizadas de la retirada y de las invitaciones, incluidas en la suite completa:

```powershell
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it '-Dtest=ReportServiceTest' '-Dit.test=ProcessingMigrationPostgresIT#upgradeRefusesSilentLossAndRetainsPendingDeliveries,DevelopmentSeedPostgresIT,ProcessingPostgresIT#workHttpCycleAndStrictVariants+archiveAndClassificationAreAtomicAndIndependentOfTheRanking+routingTransferAndLateReportsFollowCurrentDepartment+stageThreePublicTracking,UserRepositoryPostgresIT#cleanupSkipsEveryHistoricalForeignKeyBeforeLimitingBatch'
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it '-Dtest=ReportServiceTest' '-Dit.test=StaffInvitationPostgresIT'
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it '-Dtest=ReportServiceTest' '-Dit.test=ProcessingPostgresIT#historyInputsKeepPublicReasonsAndOmitPrivateText+coordinatedReaderCanFollowValidatedResponsesWithoutIdentitiesOrInternalReviews'
```

Con el entorno Python del [README](../README.md) preparado:

```powershell
docker compose --env-file audit-service/.env.example -f compose.audit.yaml config --quiet
docker compose --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile demo config --quiet
docker compose --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile web config --quiet
docker compose -p up-audit-check-independent --env-file audit-service/.env.example -f compose.audit.yaml up -d --build --wait --wait-timeout 180
$env:COMPOSE_PROJECT_NAME='up-audit-check-independent'
pwsh -NoProfile -File audit-service/scripts/verify-compose.ps1
docker compose -p up-audit-check-independent --env-file audit-service/.env.example -f compose.audit.yaml stop
docker compose -p up-audit-check-close --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml up -d --build --wait --wait-timeout 180
node audit-service/scripts/integration-e2e.mjs up-audit-check-close
docker run --rm --network up-audit-check-close_default -v "${PWD}/k6:/scripts:ro" grafana/k6:1.4.2 run /scripts/scenarios/smoke-audit.js
docker compose -p up-audit-check-close --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml stop
docker compose -p up-audit-check-seed15 --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile demo up -d --build
# Esperar a que db-seed termine correctamente antes de la segunda invocación
docker compose -p up-audit-check-seed15 --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile demo run --rm --no-deps db-seed
```

La comprobación de DLQ y los recorridos de Chrome se realizaron con herramientas locales temporales. Las condiciones y resultados anteriores permiten repetirlos manualmente. No forman parte de los contadores de las suites.

## Revisión antes de la Pull Request

La integración y la retirada del registro municipal están listas para revisión humana en esta rama. La decisión de despliegue en bases con información anterior requiere comprobar la conservación y recuperación de sus datos. Ningún entorno cloud se ha modificado. No se ha realizado commit, push ni apertura de PR.

- El histórico del servicio conserva la verificación de la primera entrega. Se han añadido la guía integrada, la matriz de operaciones, este informe y el registro de continuidad. Se han actualizado los README, el contrato de eventos, OpenAPI, la arquitectura, el modelo, las instrucciones de desarrollo y despliegue, los pendientes y las notas de diseño y ADR sin modificar la aprobación de DD-009.
- El [C4 integrado y la secuencia](../../docs/diagrams/audit-service.md) reflejan la solución. La [instantánea general draw.io y SVG](../../docs/diagrams/README.md) sigue pendiente de actualización conjunta. No se dispuso del exportador de diagrams.net.
- Queda revisar las alertas de dependencias del frontend y los avisos de Javadoc y Redocly. No se ejecutaron CodeQL ni los workflows remotos. La diferencia local de OpenAPI deberá desaparecer al incluir ambos artefactos generados con los cambios de contrato y ejecutar el check contra esa revisión.
- Las pruebas no cubren la recuperación de históricos productivos, alta disponibilidad, TLS de producción ni todas las combinaciones de permisos y operaciones futuras. La revisión de accesibilidad se limitó a lo descrito en la comprobación web.

### Inventario de archivos

El estado previo a revisión comprende 38 archivos nuevos, 115 modificados y 5 retirados. La lista se obtuvo con `git -c core.quotepath=false status --short --untracked-files=all`. El índice está intacto. Los cambios de plantillas de entorno solo incluyen ejemplos. Se revisó también el contenido nuevo que queda fuera de `git diff --stat`.

<details>
<summary>Ver las 158 rutas por orden alfabético (?? nuevo, M modificado, D retirado)</summary>

```text
M .github/workflows/audit-service.yml
M .github/workflows/ci.yml
M .gitignore
?? audit-service/.env.integration.example
M audit-service/dev/rabbitmq/provision.mjs
M audit-service/docs/decisions.md
M audit-service/docs/event-contract.md
?? audit-service/docs/event-v2.schema.json
?? audit-service/docs/integration-coverage.md
?? audit-service/docs/integration-progress.md
?? audit-service/docs/integration.md
?? audit-service/docs/verification-integration.md
M audit-service/docs/verification.md
M audit-service/pom.xml
M audit-service/README.md
M audit-service/scripts/dlq.py
?? audit-service/scripts/event_route.py
M audit-service/scripts/generate-event-schema.mjs
?? audit-service/scripts/integration-e2e.mjs
M audit-service/scripts/publish-fixture.py
?? audit-service/scripts/sync-producer-contract.mjs
M audit-service/scripts/verify-compose.ps1
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/config/HealthConfig.java
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/AuditConsumer.java
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/AuditMessage.java
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/EventContract.java
?? audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/EventRulesV2.java
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/repository/EventRepository.java
M audit-service/src/main/java/es/grupo18/urbanpulse/audit/service/HistoryProjection.java
?? audit-service/src/main/resources/db/migration/V3__accept_event_v2.sql
M audit-service/src/test/java/es/grupo18/urbanpulse/audit/AuditServiceIT.java
?? audit-service/src/test/resources/history/corrections.json
?? audit-service/src/test/resources/history/information.json
?? audit-service/src/test/resources/history/reassociation.json
?? audit-service/src/test/resources/history/rejection.json
?? audit-service/src/test/resources/history/transfer.json
?? audit-service/src/test/resources/history/work.json
M backend/.env.example
M backend/dev/database/seed.sql
M backend/pom.xml
M backend/src/main/java/es/grupo18/urbanpulse/attachment/model/Attachment.java
M backend/src/main/java/es/grupo18/urbanpulse/attachment/service/AttachmentService.java
M backend/src/main/java/es/grupo18/urbanpulse/attachment/service/WorkEvidenceService.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/messaging/AuditMessage.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/messaging/EventContract.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/messaging/EventRulesV2.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/messaging/InvalidEventException.java
D backend/src/main/java/es/grupo18/urbanpulse/audit/model/AuditEvent.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/outbox/AuditRecorder.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/outbox/CatalogChanges.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/outbox/OutboxPublisher.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/outbox/OutboxRecorder.java
?? backend/src/main/java/es/grupo18/urbanpulse/audit/outbox/OutboxStore.java
D backend/src/main/java/es/grupo18/urbanpulse/audit/repository/AuditEventRepository.java
M backend/src/main/java/es/grupo18/urbanpulse/audit/service/AuditAccessService.java
M backend/src/main/java/es/grupo18/urbanpulse/auth/service/EmailVerificationCleanup.java
M backend/src/main/java/es/grupo18/urbanpulse/categories/service/CategoryService.java
M backend/src/main/java/es/grupo18/urbanpulse/duplicates/service/DuplicateService.java
M backend/src/main/java/es/grupo18/urbanpulse/identity/model/RoleCode.java
M backend/src/main/java/es/grupo18/urbanpulse/identity/service/UserService.java
M backend/src/main/java/es/grupo18/urbanpulse/incidents/repository/IncidentRepository.java
M backend/src/main/java/es/grupo18/urbanpulse/invitations/dto/GlobalInvitationRequest.java
M backend/src/main/java/es/grupo18/urbanpulse/invitations/dto/InvitationRequest.java
M backend/src/main/java/es/grupo18/urbanpulse/invitations/service/StaffInvitationService.java
M backend/src/main/java/es/grupo18/urbanpulse/organization/service/DepartmentMembershipService.java
M backend/src/main/java/es/grupo18/urbanpulse/organization/service/DepartmentService.java
M backend/src/main/java/es/grupo18/urbanpulse/organization/service/MunicipalOrganization.java
M backend/src/main/java/es/grupo18/urbanpulse/processing/repository/UrgentWithdrawal.java
M backend/src/main/java/es/grupo18/urbanpulse/processing/repository/WorkHistoryRepository.java
M backend/src/main/java/es/grupo18/urbanpulse/processing/service/CommentService.java
M backend/src/main/java/es/grupo18/urbanpulse/processing/service/ProcessingService.java
M backend/src/main/java/es/grupo18/urbanpulse/reports/api/ReportController.java
D backend/src/main/java/es/grupo18/urbanpulse/reports/dto/HistoryEventDTO.java
D backend/src/main/java/es/grupo18/urbanpulse/reports/dto/HistoryPageDTO.java
D backend/src/main/java/es/grupo18/urbanpulse/reports/repository/TrackingRepository.java
M backend/src/main/java/es/grupo18/urbanpulse/reports/service/ReportService.java
M backend/src/main/resources/application.properties
?? backend/src/main/resources/db/migration/V2__audit_outbox.sql
?? backend/src/main/resources/db/migration/V3__auditor_role.sql
?? backend/src/main/resources/db/migration/V4__retire_local_audit.sql
M backend/src/test/java/es/grupo18/urbanpulse/attachment/integration/AttachmentServicePostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/attachment/service/WorkEvidenceServiceTest.java
?? backend/src/test/java/es/grupo18/urbanpulse/audit/AuditOutboxPostgresIT.java
?? backend/src/test/java/es/grupo18/urbanpulse/audit/AuditPublisherIT.java
M backend/src/test/java/es/grupo18/urbanpulse/audit/integration/AuditAccessPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/auth/integration/AuthenticationPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/categories/integration/CategoryPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/categories/service/CategoryServiceTest.java
M backend/src/test/java/es/grupo18/urbanpulse/duplicates/integration/DuplicatePostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/identity/integration/UserRepositoryPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/identity/service/UserServiceTest.java
M backend/src/test/java/es/grupo18/urbanpulse/invitations/integration/StaffInvitationPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/maps/integration/MapPerformancePostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/maps/integration/MapPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/organization/integration/DepartmentPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/organization/service/DepartmentMembershipServiceTest.java
M backend/src/test/java/es/grupo18/urbanpulse/organization/service/DepartmentServiceTest.java
M backend/src/test/java/es/grupo18/urbanpulse/processing/DevelopmentSeedPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/processing/ProcessingMigrationPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/processing/ProcessingPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/reports/integration/ReportPostgresIT.java
M backend/src/test/java/es/grupo18/urbanpulse/reports/service/ReportServiceTest.java
M backend/src/test/java/es/grupo18/urbanpulse/urban_context/integration/UrbanAssetControllerIT.java
?? compose.audit-integration.yaml
M compose.yaml
M docs/adr/ADR-006-flyway.md
M docs/adr/ADR-009-rbac-departamentos-equipos.md
M docs/adr/ADR-014-incidencias-concurrencia-historial.md
M docs/api/audit-service/openapi.yaml
M docs/api/openapi.html
M docs/api/openapi.yaml
M docs/api/openapi/base-openapi.yaml
M docs/api/openapi/components/schemas/incidencias.yaml
M docs/api/openapi/components/schemas/invitaciones.yaml
M docs/api/openapi/components/schemas/usuarios.yaml
M docs/api/openapi/paths/incidencias.yaml
M docs/architecture.md
M docs/deployment.md
M docs/design-docs/DD-001-identidad.md
M docs/design-docs/DD-002-expediente.md
M docs/design-docs/DD-009-auditoría.md
M docs/development.md
M docs/diagrams/audit-service.md
M docs/diagrams/README.md
M docs/domain-model.md
M docs/pending.md
M frontend/.env.example
M frontend/Dockerfile
M frontend/Dockerfile.dev
M frontend/scripts/core.test.cjs
M frontend/scripts/integration.cjs
M frontend/scripts/revision-regression.cjs
?? frontend/src/app/(demo)/audit.tsx
M frontend/src/app/(demo)/index.tsx
?? frontend/src/app/(demo)/reports.tsx
M frontend/src/components/Shell.tsx
M frontend/src/components/ui.tsx
M frontend/src/config/api.ts
?? frontend/src/features/Audit.tsx
M frontend/src/features/Incidents.tsx
?? frontend/src/features/Reports.tsx
M frontend/src/services/hooks.ts
M frontend/src/services/http.ts
M frontend/src/services/permissions.ts
M frontend/src/types/api.ts
?? frontend/src/types/audit.ts
M k6/lib/auth.js
M k6/lib/checks.js
M k6/lib/config.js
M k6/lib/http.js
M k6/lib/reads.js
M k6/README.md
M k6/run-all-k6.ps1
?? k6/scenarios/smoke-audit.js
M k6/scenarios/smoke-incidents-write.js
M k6/scenarios/staff-read.js
M k6/tests/offline.test.mjs
M README.md
```

</details>

```powershell
git status --short
git diff --stat
git diff --check
git diff --cached --stat
```

El control de espacios de Git pasó y la comparación del índice no devolvió cambios. Los proyectos de ensayo quedaron detenidos con sus volúmenes conservados.

## Verificación independiente previa a la Pull Request — 15/12/2026

Se ha repetido la verificación desde el entorno local de desarrollo en Windows, independientemente de las ejecuciones anteriores de Codex.

| Comprobación                             | Resultado                                                       |
| ---------------------------------------- | --------------------------------------------------------------- |
| Backend: `clean verify -Ppostgres-it`    | BUILD SUCCESS, 278 pruebas de integración superadas, 7 min 38 s |
| Audit Service: pruebas unitarias         | 24/24                                                           |
| Audit Service: pruebas de integración    | 34/34                                                           |
| Frontend: pruebas automatizadas          | 19/19                                                           |
| TypeScript                               | Sin errores                                                     |
| ESLint                                   | Sin errores                                                     |
| Exportación web de Expo                  | Correcta                                                        |
| Reproducibilidad de OpenAPI YAML y HTML  | SHA-256 coincidentes                                            |
| Docker Compose v5.6.1                    | Arranque correcto                                               |
| Liveness, ingestion y queries            | UP                                                              |
| Reportes del seed                        | 10.000                                                          |
| Acontecimientos publicados desde Outbox  | 11.572                                                          |
| Acontecimientos persistidos en auditoría | 11.572                                                          |
| Publicaciones pendientes o en curso      | 0                                                               |
| Comprobación funcional del dashboard     | Correcta                                                        |

No se han requerido correcciones adicionales durante esta verificación.

Los escenarios de recuperación ante fallos y equivalencia del historial están respaldados por las pruebas automatizadas y las ejecuciones anteriores documentadas, sin repetirlos manualmente en esta sesión.

La auditoría de dependencias del frontend identifica nueve vulnerabilidades (cuatro moderadas, cuatro altas y una crítica). Los archivos package.json y package-lock.json no presentan cambios respecto a la base de la rama. Se recomienda gestionar su resolución separadamente, evitando actualizaciones incompatibles de Expo.

No se han realizado operaciones contra infraestructura cloud ni subidas reales de fotografías.
