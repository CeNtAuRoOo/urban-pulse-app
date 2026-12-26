# Operación y diagnóstico

Usa los [comandos del proyecto](../scripts/README.md) desde la raíz. Consulta primero el estado del modo activo y los registros del servicio afectado. Los ejemplos de esta guía utilizan únicamente datos locales de ensayo.

## Arranque y disponibilidad

En `dev` espera la salida correcta de `db-seed-dev` y `rabbit-init-dev`. La primera tarea carga la demostración tras las migraciones. La segunda crea los usuarios, permisos y colas. La carga inicial puede terminar antes de que se haya ingerido el último evento.

| Sonda GET | Qué indica | Qué revisar ante un fallo |
| --- | --- | --- |
| `8080/actuator/health/liveness` | Proceso del backend | Arranque de Spring y errores de aplicación |
| `8080/actuator/health/readiness` | Aplicación preparada y PostgreSQL accesible | Conexiones de PostGIS, permisos y migración V1 |
| `8081/actuator/health/liveness` | Proceso de auditoría | Arranque del lector |
| `8081/actuator/health/ingestion` | Base propia, escritura, broker y consumidores de ambas versiones | Privilegios, modo de la base, colas, permisos y consumidores |
| `8081/actuator/health/queries` | Lectura local y disponibilidad de la autorización remota | Base de auditoría, conectividad y clave técnica compartida |
| `8082/actuator/health` | Proceso de contexto urbano | Conexión a PostgreSQL/PostGIS, esquema `urban_context` y Flyway |

Los puertos son locales. Actuator solo expone el estado de salud. La sonda interna `GET /internal/v1/audit-access/health` permanece protegida por la clave de servicio y verifica la disponibilidad del dominio para auditoría. El backend puede aceptar escrituras con RabbitMQ caído. El envío se controla con `AUDIT_PUBLISHER_ENABLED`. Si lo deshabilitas, los hechos siguen acumulándose en la Outbox. El consumidor puede recibir mientras la autorización no esté disponible. Consulta el [mapa de dependencias](diagrams/sistema-disponibilidad.mmd).

Para fallos de correo revisa Mailpit en `http://localhost:9999`. Si falta una evidencia, comprueba los permisos del recurso padre y la configuración del bucket. Un fallo de confirmación de la base requiere conciliar metadatos y objetos antes de borrar archivos. Véase [almacenamiento](design-docs/DD-008-almacenamiento-imagenes.md).

## Configuración y diagnóstico

Arranca `./scripts/run.ps1 -Mode integration -Build -Seed`. Las [reglas de envío](architecture.md#entrega-de-eventos) y los [estados de la Outbox](diagrams/auditoria-outbox.mmd) permiten distinguir pendientes del productor, entregas en vuelo y hechos persistidos.

Ejecutar sobre el proyecto integrado de ejemplo, con el vhost de la plantilla. Las consultas excluyen cuerpos y datos de identidad.

~~~powershell
$stack = @('compose','-p','urban-pulse-integration-v1','--env-file','scripts/env/compose.env','--env-file','scripts/env/backend.integration.env','--env-file','scripts/env/audit.integration.env','--profile','integration')
docker @stack ps -a
docker @stack exec -T postgres psql -U urbanpulse -d urban-pulse -c "select state, failure_code, count(*), max(attempts), min(recorded_at) from audit_outbox where state <> 'PUBLISHED' group by state, failure_code"
docker @stack exec -T rabbitmq rabbitmqctl list_queues -p urbanpulse name messages_ready messages_unacknowledged consumers
foreach ($group in 'liveness','ingestion','queries') {
    Invoke-WebRequest "http://localhost:8081/actuator/health/$group" -SkipHttpErrorCheck | Select-Object StatusCode,Content
}
~~~

- Si aumenta la antigüedad de pendientes, revisar el log AUDIT_OUTBOX, la conectividad, las credenciales del productor y el enlace de audit.v2. Recuperar el broker y esperar la siguiente reserva. No liberar reservas vigentes ni editar el payload manualmente.
- La salud de ingesta requiere los dos consumidores activos, conexión al broker, consulta SQL, permiso de inserción y modo de escritura. La sonda no inserta filas ni garantiza el próximo commit. Si falta uno, revisar cola, permisos y conexión a la BD. La liveness no depende del backend. Con queries en 503 revisar identidad, clave técnica y conectividad. Volver a consultar una vez recuperado.
- Si `AUDIT_OUTBOX` indica `enabled=false`, comprobar el entorno efectivo antes de activar la entrega. `failed` cuenta problemas pendientes actuales. Una vez anotado el éxito, una entrega con varios intentos deja de sumar como fallo activo.

## Cuarentena y reenvío controlado

Usar una terminal privada con [Python y Pika](../backend/README.md#3-python-y-modelo-compose) y credenciales del operador autorizadas para el entorno. En el ejemplo manual, comprobar mediante `docker @stack port rabbitmq 5672` que el puerto local pertenece a esa pila. Verificar el vhost `urbanpulse`, los permisos y las políticas con `docker @stack exec -T rabbitmq rabbitmqctl list_policies -p urbanpulse`. La inspección pasiva de cantidad es suficiente para supervisar.

~~~powershell
# Solo en la demostración local aislada y con los valores sintéticos de su plantilla.
$env:RABBITMQ_HOST = '127.0.0.1'
$env:RABBITMQ_PORT = '5673'
$env:RABBITMQ_VHOST = 'urbanpulse'
Get-Content scripts/env/compose.env | ForEach-Object {
    if ($_ -match '^(RABBITMQ_ADMIN_(?:USER|PASSWORD))=(.+)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
& $py -B tools/rabbitmq/dlq.py status
& $py -B tools/rabbitmq/dlq.py inspect
~~~

`status` usa declaración pasiva y no extrae mensajes. `inspect` toma solo la primera entrega disponible, muestra su huella y, si son interpretables, el UUID y la versión. La devuelve a la cola mediante NACK. Es una entrega real que puede cambiar el orden y su contador. Evitar inspecciones en bucle.

1. Contrastar la huella con `AUDIT_QUARANTINED` y diagnosticar el rechazo. Un conflicto de contenido para el mismo UUID exige investigación del origen. Si el cuerpo no es interpretable, conservarlo para revisión restringida. No fabricar una versión ni modificar manualmente los bytes.
2. Una vez corregida la causa, asignar a `$id`, `$version` y `$sha256` los tres valores del diagnóstico autorizado. Ejecutar una sola vez `& $py -B tools/rabbitmq/dlq.py replay-one $id $version $sha256`. El script valida la entrega actual. Si cambió o falta, se detiene. No recorre otras entradas hasta encontrarla.
3. El reenvío conserva bytes, versión y UUID originales. Requiere `mandatory` y confirmación positiva antes del ACK en DLQ. Ante retorno, NACK o incertidumbre el cierre del canal deja la entrega sin confirmar. Un corte entre confirmaciones puede duplicarla. Comprobar ambas colas y la fila con el mismo UUID y contenido en auditoría antes de cerrar la incidencia. Terminar la sesión privada.

## Demostración sin dominio

Detén el entorno integrado y arranca `./scripts/run.ps1 -Mode audit -Build`. El perfil local utiliza `Dockerfile.dev`. El verificador independiente construye la imagen optimizada en su propio proyecto. El perfil manual levanta el doble de autorización en 8082, auditoría en 8081, PostgreSQL en 5433 y RabbitMQ en 5673 con consola en 15673. Espera a que las tres sondas del lector respondan correctamente.

### Publicar y leer un hecho sintético

El doble reconoce tokens `fixture-` predefinidos y un reporte sintético. No hay login ni API pública de escritura en auditoría. Con la pila manual anterior, verificar el puerto AMQP y su proyecto antes de publicar. Usar el [intérprete `$py`](../backend/README.md#3-python-y-modelo-compose) ya preparado. El siguiente ejemplo carga solo las credenciales públicas del emisor del ensayo.

```powershell
$stack = @('compose','-p','urban-pulse-audit','--env-file','scripts/env/compose.env','--env-file','scripts/env/backend.integration.env','--env-file','scripts/env/audit.independent.env','--profile','audit')
if ((docker @stack port rabbitmq 5672) -ne '127.0.0.1:5673') { throw 'Puerto AMQP inesperado' }
$env:RABBITMQ_HOST = '127.0.0.1'
$env:RABBITMQ_PORT = '5673'
$env:RABBITMQ_VHOST = 'urbanpulse'
Get-Content scripts/env/audit.independent.env | ForEach-Object {
    if ($_ -match '^(RABBITMQ_PRODUCER_(?:USER|PASSWORD))=(.+)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
& $py -B tools/rabbitmq/publish-fixture.py docs/events/examples/report-created.json
```

La confirmación es del broker. Una vez ingerido el [ejemplo](events/examples/report-created.json), las siguientes consultas muestran el alta. Repetir el envío con el mismo UUID y contenido debe conservar una sola fila. Un hecho nuevo necesita otro UUIDv7. Cierra la terminal al terminar.

```powershell
$api = 'http://127.0.0.1:8081/api/v1'
$headers = @{ Authorization = 'Bearer fixture-admin' }
Invoke-RestMethod "$api/audit-events?pageSize=20&action=REPORT_CREATED" -Headers $headers
Invoke-RestMethod "$api/audit-events/019b0000-0000-7000-8000-000000000100" -Headers $headers
Invoke-RestMethod "$api/audit-statistics?fromDate=2026-11-30T00:00:00Z&toDate=2026-11-30T23:59:59Z" -Headers $headers
Invoke-RestMethod "$api/reports/019b0000-0000-7000-8000-000000000030/history" -Headers @{ Authorization = 'Bearer fixture-citizen' }
```

El historial por cursor puede estar vacío o incompleto aunque el GET esté autorizado. La primera incorporación al expediente se toma de la asociación vigente. ADMIN y AUDITOR pueden consultar el registro, el detalle de evento y las estadísticas de hasta 31 fechas UTC inclusivas. AUDITOR por sí solo carece de acceso funcional al reporte. El [doble](../audit-service/dev/backend-fixture/server.mjs) solo simula decisiones. Sus controles `/_fixture/state` y `/_fixture/reset` requieren la clave técnica y no forman parte del contrato municipal.

## Recuperación

Antes de reabrir escrituras tras una interrupción, contrasta los UUID y el contenido de ambas bases, la antigüedad de pendientes y la cuarentena. Consulta el [orden de activación](deployment.md#orden-de-activación-y-comprobación) y los [límites operativos](pending.md#operación).
