# UrbanPulse Audit Service

[Integración con el backend real](docs/integration.md) · [Cobertura por operación](docs/integration-coverage.md) · [Verificación de la segunda entrega](docs/verification-integration.md). DD-009 sigue en borrador. El [desarrollo habitual](../docs/development.md) ya incluye Audit Service, RabbitMQ y PostgreSQL de auditoría con el backend real. Los comandos de esta página corresponden al modo independiente con doble de autorización y mensajes sintéticos.

Java 25, Spring Boot **4.1.3** (igual que backend), Maven, Spring MVC/Security/AMQP, JDBC, PostgreSQL 18, Flyway y Bean Validation. Tests JUnit con PostgreSQL y RabbitMQ reales mediante Testcontainers. No necesita PostGIS, SMTP ni S3.

- [Contrato JSON v1/v2 y catálogo](docs/event-contract.md) · [Schema v1](docs/event-v1.schema.json) · [Schema v2](docs/event-v2.schema.json).
- [OpenAPI del servicio](../docs/api/audit-service/openapi.yaml).
- [Decisiones, contrato REST y límites](docs/decisions.md).
- [C4 complementario y secuencia de autorización](../docs/diagrams/audit-service.md).

## Ejecución con Docker Compose

Desde la raíz, con Docker Compose v2 y puertos 8081, 8082, 5433, 5673 y 15673 libres:

```powershell
Copy-Item audit-service/.env.example audit-service/.env
docker compose --env-file audit-service/.env -f compose.audit.yaml up --build -d
docker compose --env-file audit-service/.env -f compose.audit.yaml ps -a
```

No sobrescribir un `.env` ya personalizado. Los valores del ejemplo son exclusivamente sintéticos. El bootstrap SQL local fija el nombre `audit_writer`; no cambiar ese usuario sin adaptar el aprovisionamiento. Las contraseñas se proporcionan por entorno. Flyway usa el propietario de auditoría para migrar; el pool ordinario usa audit_writer. La API solo recibe la credencial RabbitMQ de consumo, no la del administrador ni la del productor. Los usuarios técnicos y topología se crean desde el contenedor temporal rabbit-init.

| Componente | Dirección local | Persistencia |
| --- | --- | --- |
| Audit Service | http://localhost:8081 | Aplicación sin estado |
| PostgreSQL auditoría | localhost:5433/audit | Volumen audit-data |
| Doble HTTP del backend | http://localhost:8082 | Estado sintético en memoria |
| RabbitMQ AMQP | localhost:5673, vhost urbanpulse | Volumen rabbit-data |
| RabbitMQ Management | http://localhost:15673 | Usuario operativo del .env |

Los puertos solo se enlazan a loopback. `docker compose … stop` y `start` conservan bases y colas. `down` también conserva los volúmenes; **no usar `down -v` para ensayos de recuperación**, porque elimina los datos. Flyway aplica V2 y V3 también a la base de auditoría existente, sin limpiar sus eventos. Detener el Compose principal antes del ensayo independiente porque comparte puertos con este modo.

Las consultas pueden devolver 503 mientras arranca el backend. El proceso y el consumo no dependen de ella. Consultar:

```powershell
Invoke-RestMethod http://localhost:8081/actuator/health/liveness
Invoke-RestMethod http://localhost:8081/actuator/health/queries
Invoke-RestMethod http://localhost:8081/actuator/health/ingestion
docker compose --env-file audit-service/.env -f compose.audit.yaml logs --tail 100 audit-service
```

El healthcheck del contenedor comprueba proceso; no afirma disponibilidad de todas las consultas. Los grupos queries/ingestion distinguen las capacidades. Ninguno publica detalles de conexión.

## Variables y ejecución sin contenedor de aplicación

`.env.example` contiene todas las variables requeridas: AUDIT_DB_URL/USER/PASSWORD para ejecución; AUDIT_MIGRATOR_USER/PASSWORD para Flyway; BACKEND_BASE_URL, AUDIT_SERVICE_KEY, BACKEND_CONNECT_TIMEOUT (2s) y BACKEND_READ_TIMEOUT (3s); RABBITMQ_HOST/PORT/VHOST y CONSUMER_USER/PASSWORD; CORS_ALLOWED_ORIGINS separados por comas. PORT tiene valor predeterminado 8081. AUDIT_CONSUMER_ENABLED permite detener el listener para ensayos; no afecta al emisor inexistente. ADMIN/PRODUCER de RabbitMQ son solo de aprovisionamiento/pruebas.

Con Java 25 y Maven, desde la raíz en PowerShell:

```powershell
docker compose --env-file audit-service/.env -f compose.audit.yaml up -d audit-postgres backend-fixture rabbit-init
Get-Content audit-service/.env | Where-Object { $_ -match '^[A-Z_]+=' } | ForEach-Object {
    $auditPair = $_ -split '=', 2
    [Environment]::SetEnvironmentVariable($auditPair[0], $auditPair[1], 'Process')
}
$env:BACKEND_BASE_URL = "http://localhost:8082"
mvn -B -ntp -f audit-service/pom.xml spring-boot:run
```

No ejecutar simultáneamente aplicación local y contenedor en 8081. El parser mostrado sirve para el archivo sencillo del ejemplo, no interpreta sintaxis shell ni comillas.

## Publicación sintética y consultas

El servicio no tiene endpoints de escritura ni login. El doble HTTP acepta exclusivamente tokens opacos predefinidos: fixture-admin, fixture-auditor, fixture-citizen, fixture-operator, fixture-coordinator, fixture-other y fixture-technician. No firma ni valida JWT.

```powershell
$auditToken = 'fixture-admin'
Invoke-RestMethod http://localhost:8081/api/v1/audit-events -Headers @{ Authorization = "Bearer $auditToken" }
```

Reporte sintético: `019b0000-0000-7000-8000-000000000030`, incidencia `…0020`, departamento `…0010`. Son datos del doble, sin correspondencia con los seeds del backend. Los tokens fixture-invalid, fixture-revoked o cualquier token desconocido devuelven 401; fixture-unverified devuelve 403.

El doble permite POST /_fixture/state con la clave técnica y JSON parcial: admin/auditor/coordinator (booleanos), incidentId, status, version y mode (normal, revoked, unavailable, malformed, timeout). POST /_fixture/reset restaura el estado. Estos controles solo existen en el doble; no son API de UrbanPulse. Detener backend-fixture simula caída real del servidor HTTP.

Para utilizar el backend real, configurar AUDIT_SERVICE_KEY con el mismo secreto independiente en ambos procesos y BACKEND_BASE_URL con su origen (por ejemplo http://host.docker.internal:8080 desde Docker Desktop). Usar el token del login real; AUDITOR es un rol global de consulta, disponible por invitación y en el seed. Las rutas internas usan DatabaseJwtAuthenticationConverter y ReportAccess. Fuera de desarrollo, usar HTTPS y restringir la red de acceso; la clave técnica no sustituye al token del usuario.
El publicador opcional requiere Python 3 y pika únicamente como herramienta local; no es dependencia del servicio. Preparar un entorno virtual y cargar el `.env` en el proceso mediante el bloque anterior:

```powershell
python -m venv audit-service/.venv
audit-service/.venv/Scripts/python -m pip install -r audit-service/scripts/requirements.txt
audit-service/.venv/Scripts/python audit-service/scripts/publish-fixture.py audit-service/docs/examples/report-created.json
audit-service/.venv/Scripts/python audit-service/scripts/publish-fixture.py audit-service/docs/examples/reassociation.json
```

Los ejemplos son reproducibles y mantienen UUID fijos: repetir el mismo archivo prueba idempotencia. Crear otro acontecimiento requiere otro UUIDv7. Editar el contenido conservando su UUID produce conflicto y aislamiento.

```powershell
Invoke-RestMethod 'http://localhost:8081/api/v1/audit-events?page=1&pageSize=20&action=REPORT_CREATED' -Headers @{ Authorization = "Bearer $auditToken" }
Invoke-RestMethod 'http://localhost:8081/api/v1/audit-events/019b0000-0000-7000-8000-000000000100' -Headers @{ Authorization = "Bearer $auditToken" }
Invoke-RestMethod 'http://localhost:8081/api/v1/audit-statistics?reportId=019b0000-0000-7000-8000-000000000030' -Headers @{ Authorization = "Bearer $auditToken" }
Invoke-RestMethod 'http://localhost:8081/api/v1/reports/019b0000-0000-7000-8000-000000000030/history' -Headers @{ Authorization = "Bearer $auditToken" }
```

Filtros generales y estadísticas: fromDate/toDate inclusivos, actorId (filtra actorUserId), action, resourceType, resourceId, reportId e incidentId. Este último incluye origen y destino de reasociaciones. page desde 1, pageSize por defecto 20, máximo 100. Orden general descendente; historial ascendente; desempate por UUID. Agregaciones sobre todos los resultados, por acción, recurso y día UTC (sin rellenar días vacíos).

Las rutas generales requieren ADMIN/AUDITOR. El historial admite al titular y a ADMIN u OPERATOR. La coordinación vigente y el técnico que ejecuta el trabajo individual o colectivo pueden leer reportes VALIDATED de su ámbito con la identidad del titular ajeno oculta. AUDITOR por sí solo carece de acceso funcional. El cliente no controla asociación, estado ni associatedAt. Los datos se revalidan antes de devolverlos y las respuestas llevan no-store. Errores ProblemDetail: 400 parámetros inválidos, 401 identidad/token inválido, 403 correo/permisos generales, 404 recurso inexistente o reporte ajeno, 503 base indisponible o contexto cambiante, 500 saneado.

## RabbitMQ, reintentos y recuperación

Exchange directo durable `urbanpulse.audit`, claves `audit.v1` y `audit.v2`, colas quorum durables `urbanpulse.audit.v1` y `urbanpulse.audit.v2`. DLX directo durable `urbanpulse.audit.dlx`, routing key `audit.failed`, DLQ quorum `urbanpulse.audit.dlq`. El aprovisionador configura dead-letter-strategy at-least-once y overflow reject-publish. No hay TTL, auto-delete ni limpieza automática. El nodo local único no proporciona redundancia física.

Dos consumidores, prefetch 1, AUTO ack después de commit. Cuatro intentos de persistencia con pausas 1/2/4 segundos; después rechazo sin requeue hacia DLQ. Inválidos, versiones desconocidas y conflictos se aíslan inmediatamente. Caídas repetidas del proceso están además acotadas por delivery-limit 20 de la política. Un fallo de base nunca transforma un error en éxito. Los mensajes desordenados se almacenan sin revalidar negocio y se ordenan al consultar.

```powershell
docker compose --env-file audit-service/.env -f compose.audit.yaml exec rabbitmq rabbitmqctl list_queues -p urbanpulse name messages_ready messages_unacknowledged consumers
audit-service/.venv/Scripts/python audit-service/scripts/dlq.py inspect
```

Tras corregir la causa, `dlq.py replay-one` reenvía **un** original con mandatory/confirms y confirma su copia de DLQ solo después. Una interrupción entre ambas confirmaciones puede duplicar; la PK y comparación completa lo resuelven. No reproducir en bucle mensajes incompatibles/conflictivos. Nunca modificar el original para forzar su equivalencia. La herramienta necesita la credencial operativa; el consumidor carece de acceso a DLQ.

Para ensayar recuperación, detener audit-service, publicar un archivo, comprobar cola pendiente y volver a iniciarlo. Para identidad, detener backend-fixture: consultas protegidas devuelven 503 y la ingesta sigue almacenando. Reiniciar rabbitmq conserva mensajes pendientes en el volumen. Detener audit-postgres durante más de la política de reintento envía mensajes a DLQ; restablecerlo y reproducir uno cada vez. El ensayo del productor real se ejecuta mediante `integration-e2e.mjs` en el Compose integrado.

## Pruebas y alcance

```powershell
mvn -B -ntp -f audit-service/pom.xml test
mvn -B -ntp -f audit-service/pom.xml clean verify -Pintegration
node audit-service/scripts/generate-event-schema.mjs --check
node audit-service/scripts/generate-event-schema.mjs --v2 --check
node audit-service/scripts/sync-producer-contract.mjs --check
node tools/openapi/node_modules/@redocly/cli/bin/cli.js lint docs/api/audit-service/openapi.yaml docs/api/audit-internal/openapi.yaml
docker compose --env-file audit-service/.env.example -f compose.audit.yaml config --quiet
```

La suite integration requiere Docker accesible y descarga postgres:18-alpine/rabbitmq:4.2-management. Usa contenedores descartables propios y no utiliza credenciales del backend. Los tests ordinarios cubren contrato y reintentos; los IT recorren SQL, REST, API, revalidación, permisos efectivos, RabbitMQ, DLQ, commit y reinicio del broker. Los informes reales quedan en target/surefire-reports y target/failsafe-reports; [verificación documentada](docs/verification.md).

Auditoría no contiene clave de firma ni valida JWT. Las consultas protegidas dependen de disponibilidad del backend; no hay caché ni instantánea distribuida. Retención, backups, TLS productivo, dimensionamiento, pruebas cloud y recuperación de datos anteriores al corte quedan pendientes. [Decisiones y segunda entrega](docs/decisions.md).

El contrato interno está documentado en [OpenAPI interno](../docs/api/audit-internal/openapi.yaml). Flyway usa credenciales de migración distintas de audit_writer; V2 revoca concesiones amplias heredadas y concede SELECT/INSERT únicamente en audit_events. El Compose de desarrollo entrega ambas credenciales al proceso de arranque; un despliegue productivo deberá ejecutar migraciones por separado y retirar la credencial elevada del proceso permanente.

Para repetir el ensayo de caída HTTP, preparar primero el entorno Python anterior y ejecutar desde la raíz con PowerShell 7 (reinicia solo los servicios de este Compose y restaura el doble al terminar):

```powershell
./audit-service/scripts/verify-compose.ps1 -EnvFile audit-service/.env.example
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it '-Dit.test=AuditAccessPostgresIT,AuthenticationPostgresIT,ReportPostgresIT'
```