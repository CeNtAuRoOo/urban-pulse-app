# Integración de auditoría · segunda entrega

Estado de implementación a 15/12/2026. DD-009 continúa en borrador. [Matriz de producción](integration-coverage.md) · [Pruebas](verification-integration.md) · [C4 y secuencia](../../docs/diagrams/audit-service.md).

## Responsabilidades e invariantes

El backend autoriza y bloquea los recursos existentes en el orden de cada caso de uso. Persiste hechos JPA y JDBC junto con el mensaje en la misma transacción PostgreSQL. OutboxRecorder exige una transacción activa (MANDATORY), usa su conexión y valida los bytes antes de insertar. El disparador impide modificar identidad, contenido o tiempos del hecho. Si falla la escritura se revierte la operación. No hay envío síncrono a RabbitMQ. El instante UTC (microsegundos) procede del hecho, no de la publicación. Un UUIDv7 por mensaje, un requestId independiente por transacción, con suspensión y restauración en transacciones anidadas independientes. Sin FK hacia usuarios o recursos borrables.

OutboxStore reserva una fila elegible mediante FOR UPDATE SKIP LOCKED en una transacción corta independiente. PENDING → IN_FLIGHT → PUBLISHED. El token de reserva protege contra un confirm tardío de otro intento. El publicador envía fuera del bloqueo, con persistencia, mandatory, correlación por intento y messageId estable. Solo ACK sin devolución permite marcar la fila. NACK, retorno, interrupción o resultado incierto conservan el cuerpo y el UUID. El retardo exponencial empieza en un segundo y se limita a cinco minutos. Una reserva abandonada vuelve a ser elegible tras 30 s. Por defecto: confirm 5 s, sondeo 2 s, lote 20; en desarrollo habitual y en el ensayo integrado 250 ms y 100. Una caída tras enviar y antes de marcar puede duplicar entregas.

Exchange directo durable urbanpulse.audit, claves audit.v1 y audit.v2. Cada cola quorum urbanpulse.audit.v1/v2 tiene su propio consumidor. Se exige correspondencia de ruta y cuerpo. El consumidor confirma después del commit local: UUID ya almacenado con contenido igual no se duplica, con contenido distinto se aísla. DLX urbanpulse.audit.dlx, clave audit.failed, cola urbanpulse.audit.dlq. Sin TTL ni borrado automático. PUBLISHED acredita recepción por RabbitMQ, no el commit en destino. Ver [contrato](event-contract.md).

## Lectura y autorización

El navegador envía únicamente Bearer. Audit Service no dispone de la clave JWT ni de conexión con la base del backend. Para consultar usa BACKEND_BASE_URL, Bearer original y X-UrbanPulse-Service-Key (AUDIT_SERVICE_KEY compartida solo por los servidores). La capacidad de consulta general habilita a ADMIN y AUDITOR; este último no es personal de tramitación. El backend resuelve permisos efectivos, reportero visible, asociación, versiones y etiquetas; al cambiar el contexto se reintenta una vez o se descarta la respuesta. Sin decisión vigente no se entrega información. Esto no bloquea la ingesta.

GET /api/v1/reports/{reportId}/history pertenece únicamente a Audit Service. El detalle se obtiene en el backend. Se seleccionan los hechos de reporte y, si está validado, los de la incidencia actual desde associatedAt inclusive. La primera derivación se muestra una sola vez. Reapertura y retirada se distinguen por el estado previo. Se filtra antes de contar y paginar en una lectura repetible; orden por occurredAt e id ascendentes. El desempate es estable dentro de cada sistema, pero los UUID de un cambio de dominio y de un mensaje pueden diferir. El historial puede tardar en aparecer. Un fallo de historial permite reintentar sin perder el detalle. El código de usuario no selecciona el ámbito de autorización.

## Migración y orden de despliegue

1. Aprovisionar PostgreSQL de auditoría, RabbitMQ y permisos por cuenta. Instalar el consumidor compatible con ambas versiones y la V3 de auditoría antes de habilitar el productor v2.
2. Actualizar clientes y detener escritores antiguos antes del corte. El backend aplica V2 (Outbox), V3 (AUDITOR) y V4 (retirada del registro local). Una instalación nueva no necesita ningún ajuste. V4 bloquea la tabla y **rechaza el corte si contiene filas** sin confirmación explícita de archivo. No usar repair ni modificar V1.
3. En una instalación con historia que deba conservarse: detener el despliegue, exportar y verificar la copia fuera de la BD, conciliar los hechos con el destino y definir cómo se recuperarán las lecturas históricas. Solo el responsable de esa operación debe habilitar el parámetro PostgreSQL urbanpulse.legacy_audit_archived=yes en la sesión Flyway. La V4 elimina la tabla y sus filas sin CASCADE, no importa datos a Audit Service. No se configura esta confirmación en los ejemplos. Un archivo externo por sí solo no hace consultables los hechos antiguos.
4. Activar AUDIT_PUBLISHER_ENABLED=true con credenciales de productor, comprobar la ingesta y vigilar la antigüedad de pendientes. El Compose habitual y el de ensayo integrado ya lo activan. Si se lanza el backend por separado, el valor por defecto es false y la Outbox sigue acumulando mensajes. Mantener el contrato interno de autorización y las decisiones de dominio. needsArchive consulta solo prioridades, derivaciones, comentarios, transiciones, asignaciones y referencias de archivo. La limpieza de cuentas conserva sus controles locales, sin FK desde el servicio de auditoría.


## Desarrollo habitual con auditoría

Usar [compose.yaml](../../compose.yaml) para trabajar con el código montado, Maven, Expo, PostGIS, Mailpit y el almacenamiento privado de fotografías. Preparar primero los archivos del backend y el frontend según la [guía de desarrollo](../../docs/development.md). Si ya estaban configurados, basta con añadir el archivo de interpolación local en la raíz y arrancar desde allí:

~~~powershell
if (!(Test-Path .env)) { Copy-Item audit-service/.env.example .env }
docker compose config --quiet
docker compose up -d --build
docker compose ps -a
docker compose logs db-seed rabbit-init
docker compose exec postgres psql -U urbanpulse -d urban-pulse -c "select state, count(*) from audit_outbox group by state"
docker compose exec rabbitmq rabbitmqctl list_queues -p urbanpulse name messages consumers
Invoke-RestMethod http://localhost:8081/actuator/health/ingestion
Invoke-RestMethod http://localhost:8081/actuator/health/queries
~~~

El archivo raíz se usa para interpolar las variables concretas de cada servicio. No se entrega entero a los procesos. Las credenciales de la plantilla son sintéticas y públicas. Para personalizarlas hacerlo antes de inicializar los almacenes. El backend usa la cuenta de publicación, el consumidor la de lectura y rabbit-init las de aprovisionamiento. La delegación se dirige a `http://backend:8080` con una clave común y el Bearer del usuario. La configuración de CORS en la raíz se aplica a los dos servidores. Solo las URL públicas se exponen a Expo mediante `frontend/.env` y los valores por defecto de su plantilla.

En http://localhost:8888 el titular consulta su reporte y el historial de la API de auditoría. ADMIN y AUDITOR acceden al panel. La salud de ingesta indica disponibilidad de ambos consumidores. Para confirmar que se ha entregado el seed, comprobar además que no hay filas pendientes ni mensajes en cola y contrastar el destino. Un fallo de transporte no impide que el backend arranque y confirme operaciones mientras el dominio admita escrituras.

Detener con `docker compose stop` y reanudar con `docker compose up -d`. El volumen dev-data tiene tres subdirectorios que cada almacén monta por separado. Su ciclo de vida común conserva la correspondencia de los UUID del seed y la Outbox al recrear contenedores. No vaciar ni restaurar parcialmente los directorios. Si se necesita una carga nueva, detener el proyecto anterior y usar otro nombre con `-p`. No ejecutar los modos siguientes en paralelo sobre los mismos puertos.

## Ensayo integrado desde la raíz (PowerShell)

Requiere Docker Compose v2, JDK 25, Maven, Node 24, npm y los puertos de desarrollo libres. Las plantillas son solo para laboratorio. El JAR se monta en solo lectura: reconstruirlo antes de levantar el backend y recrear el contenedor tras cambiarlo. Usar proyectos distintos para ensayos y carga masiva.

~~~powershell
mvn -B -ntp -f backend/pom.xml package -DskipTests
docker compose -p up-audit-check-local --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml up -d --build --wait --wait-timeout 180
node audit-service/scripts/integration-e2e.mjs up-audit-check-local
docker run --rm --network up-audit-check-local_default -v "${PWD}/k6:/scripts:ro" grafana/k6:1.4.2 run /scripts/scenarios/smoke-audit.js
docker compose -p up-audit-check-local --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile web up -d frontend
~~~

El E2E exige el prefijo up-audit-check-, puertos publicados en loopback, marca compose-dev y V4. Detiene y recupera componentes del proyecto indicado. En una BD vacía instala solo las identidades sintéticas. Abrir http://localhost:8888 y usar las cuentas demo.citizen, demo.admin, demo.operator o demo.auditor del dominio urbanpulse.test (contraseña de desarrollo: demo-password). La aplicación Expo necesita EXPO_PUBLIC_API_URL y EXPO_PUBLIC_AUDIT_API_URL, sin secretos. El origen web debe figurar en CORS_ALLOWED_ORIGINS de ambas API. No usar localhost del navegador en una compilación remota; ver [despliegue](../../docs/deployment.md).

Para el conjunto de datos completo, detener primero el proyecto anterior y usar otro vacío:

~~~powershell
docker compose -p up-audit-check-local --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml stop
docker compose -p up-audit-check-demo --env-file audit-service/.env.integration.example -f compose.audit-integration.yaml --profile demo up -d --build
~~~

El seed espera a Flyway V4, usa bloqueo transaccional, una etapa temporal seed_facts y el marcador dev_seed_completed. No combinar la carga de identidades mínimas con el seed completo. Mantener emparejados los volúmenes de dominio, broker y auditoría: la carga usa UUID deterministas pero fechas relativas. No reinstalar solo una base frente a eventos anteriores. Los 10 000 reportes generan una cola que tarda en vaciarse: comprobar pendientes antes de comparar resultados. No usar las credenciales de laboratorio fuera de este entorno. SMTP y almacenamiento no representan una integración cloud.

## Modo independiente

En otro proyecto y con los puertos libres, ejecutar:

~~~powershell
docker compose -p up-audit-check-independent --env-file audit-service/.env.example -f compose.audit.yaml up -d --build --wait --wait-timeout 180
$env:COMPOSE_PROJECT_NAME='up-audit-check-independent'
pwsh -NoProfile -File audit-service/scripts/verify-compose.ps1
~~~

El script usa PowerShell 7 y Python con pika en audit-service/.venv; ver [preparación y ejemplos](../README.md). Este modo usa backend-fixture; no prueba el productor municipal. No reutilizar su URL de identidad para el entorno integrado.

## Configuración y diagnóstico

Partir de [la plantilla integrada](../.env.integration.example) o [la independiente](../.env.example). Nunca copiar secretos en el repositorio ni en variables EXPO_PUBLIC. Para despliegues separados configurar también las variables inyectadas por Compose.

| Proceso | Parámetros y alcance |
| --- | --- |
| Backend | SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME y SPRING_DATASOURCE_PASSWORD apuntan al dominio. AUDIT_PUBLISHER_ENABLED activa el envío. AUDIT_PUBLISHER_POLL_DELAY y AUDIT_PUBLISHER_BATCH_SIZE ajustan sondeo (ms) y lote. Las propiedades audit.publisher.confirm-timeout, lease y max-delay bajo ese prefijo acotan confirmación, reserva y espera. |
| RabbitMQ | RABBITMQ_HOST, RABBITMQ_PORT y RABBITMQ_VHOST. RABBITMQ_PRODUCER_USER y RABBITMQ_PRODUCER_PASSWORD para publicar. RABBITMQ_CONSUMER_USER y RABBITMQ_CONSUMER_PASSWORD para consumir. RABBITMQ_ADMIN_USER y RABBITMQ_ADMIN_PASSWORD solo para aprovisionamiento y operación. Dentro de la red se usa rabbitmq:5672, desde el host localhost:5673. |
| Audit Service | AUDIT_DB_URL apunta exclusivamente a auditoría. AUDIT_DB_USER y AUDIT_DB_PASSWORD para la aplicación. AUDIT_MIGRATOR_USER y AUDIT_MIGRATOR_PASSWORD para Flyway. AUDIT_CONSUMER_ENABLED habilitado por defecto. BACKEND_BASE_URL, BACKEND_CONNECT_TIMEOUT y BACKEND_READ_TIMEOUT limitan la llamada de autorización. AUDIT_SERVICE_KEY debe coincidir entre servidores. |
| Web | EXPO_PUBLIC_API_URL y EXPO_PUBLIC_AUDIT_API_URL se fijan en la compilación. CORS_ALLOWED_ORIGINS se configura en los dos servidores. |

Ejecutar sobre el proyecto integrado de ejemplo, con el vhost de la plantilla. Las consultas excluyen cuerpos y datos de identidad.

~~~powershell
$stack = @('compose','-p','up-audit-check-local','--env-file','audit-service/.env.integration.example','-f','compose.audit-integration.yaml')
docker @stack ps -a
docker @stack exec -T postgres psql -U urbanpulse -d urban-pulse -c "select state, failure_code, count(*), max(attempts), min(recorded_at) from audit_outbox where state <> 'PUBLISHED' group by state, failure_code"
docker @stack exec -T rabbitmq rabbitmqctl list_queues -p urbanpulse name messages_ready messages_unacknowledged consumers
foreach ($group in 'liveness','ingestion','queries') {
    Invoke-WebRequest "http://localhost:8081/actuator/health/$group" -SkipHttpErrorCheck | Select-Object StatusCode,Content
}
~~~

- Si aumenta la antigüedad de pendientes, revisar el log AUDIT_OUTBOX, la conectividad, las credenciales del productor y el enlace de audit.v2. Recuperar el broker y esperar la siguiente reserva. No liberar reservas vigentes ni editar el payload manualmente.
- La salud de ingesta requiere los dos consumidores activos. Si falta uno, revisar cola, permisos y conexión a la BD. La liveness no depende del backend. Con queries en 503 revisar identidad, clave técnica y conectividad. Volver a consultar una vez recuperado.
- Un mensaje en DLQ requiere diagnóstico antes de reintentar. Contrastar UUID y versión con la causa del rechazo. Solo tras corregirla, y con el entorno del operador cargado en una sesión local aislada, reproducir uno y verificar su UUID en destino.

~~~powershell
Get-Content audit-service/.env.integration.example | Where-Object { $_ -match '^[A-Z_]+=' } | ForEach-Object {
    $pair = $_ -split '=', 2
    [Environment]::SetEnvironmentVariable($pair[0], $pair[1], 'Process')
}
$env:RABBITMQ_HOST='localhost'
$env:RABBITMQ_PORT='5673'
audit-service/.venv/Scripts/python audit-service/scripts/dlq.py inspect
# Solo tras diagnosticar el mensaje de cabecera
audit-service/.venv/Scripts/python audit-service/scripts/dlq.py replay-one
~~~

El script usa los bytes y UUID originales, enruta por versión y espera confirmación con mandatory antes de dar ACK en DLQ. Una devolución, NACK o versión ilegible deja el original sin confirmar. Un corte entre confirmaciones puede duplicar la entrega. No reproducir en bucle un conflicto de identidad.

## Límites operativos

Sin límite automático de crecimiento de Outbox ni política de retención acordada. El nodo local carece de redundancia física. No hay transacción distribuida, reconciliación automática ni instantánea entre páginas. Antes de un despliegue real se requieren copias y restauración probadas, gestión de secretos, TLS, aislamiento de la red interna y separación del migrador. RF18 incluye operaciones futuras fuera de esta entrega. DD-009 sigue pendiente de aprobación.
