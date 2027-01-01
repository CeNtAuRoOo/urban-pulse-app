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
| `8083/health/live` | Proceso de contexto urbano | Arranque de Uvicorn y configuración |
| `8083/health/ready` | Acceso a PostGIS y a la tabla de estaciones | Rol de API, base propia y revisión de Alembic |

Los puertos son locales. Actuator expone salud y la exportación Prometheus protegida por una credencial propia. La sonda interna `GET /internal/v1/audit-access/health` permanece protegida por la clave de servicio y verifica la disponibilidad del dominio para auditoría. El backend puede aceptar escrituras con RabbitMQ caído. El envío se controla con `AUDIT_PUBLISHER_ENABLED`. Si lo deshabilitas, los hechos siguen acumulándose en la Outbox. El consumidor puede recibir mientras la autorización no esté disponible. Consulta el [mapa de dependencias](diagrams/sistema-disponibilidad.mmd).

Para fallos de correo revisa Mailpit en `http://localhost:9999`. Si falta una evidencia, comprueba los permisos del recurso padre y la configuración del bucket. Un fallo de confirmación de la base requiere conciliar metadatos y objetos antes de borrar archivos. Véase [almacenamiento](design-docs/DD-008-almacenamiento-imagenes.md).

## Telemetría y degradación

Con `./scripts/run.ps1 -Mode integration -Build -Seed -Observability` se añaden [Grafana](http://127.0.0.1:3000/d/up-overview) y [Prometheus](http://127.0.0.1:9090/targets) locales. `-Action status` y `-Action stop` incluyen ambos contenedores. El modo habitual funciona sin ellos. Consulta la [guía de observabilidad](observability.md) para acceso, puertos, objetivos por modo, conservación de datos y retirada selectiva.

| Síntoma | Comprobación |
| --- | --- |
| Servicio sano con `up=0` | Verifica objetivo, red, clave de recogida y plazo de respuesta. Una caída de los visores deja huecos en la serie sin detener las API |
| No aparece una lectura tras el alta | Separa pendientes de Outbox, confirmación AMQP, consulta SQL de auditoría y autorización del lector. Correlaciona por UUID con los [registros JSON](observability.md#seguir-una-petición-y-su-evento) |
| Peticiones lentas | Contrasta el [p95 por ruta y fase](observability.md#consultas-de-diagnóstico) con esperas del pool, pausas de JVM y tiempos del cliente |
| `queries` devuelve 503 y `ingestion` sigue activa | Comprueba `authorize_audit` y `authorize_history`. Si contexto también responde 503, revisa `authorize_context` y la disponibilidad del dominio |
| Datos municipales sin cambios | Contrasta la última comprobación con la última publicación y el resultado del [turno de ingesta](observability.md#contexto-y-publicación). No fuerces descargas externas para diagnosticar el laboratorio |

Para ampliar el detalle en integración usa `./scripts/run.ps1 -Mode integration -Observability -LogLevel DEBUG` y vuelve a `-LogLevel INFO` al terminar. Mantén el nombre del proyecto y las opciones de servicios que deban seguir activos. En desarrollo cada arranque renueva los tres almacenes de demostración.

## Diagnóstico del panel municipal

1. Confirma la sesión y el ámbito en «Mi perfil». Revisa el filtro de alta en calendario de Madrid. Un técnico puede tener acceso al panel y cero trabajos. El mapa añade contorno provincial y rectángulo visible.
2. En un 422 del mapa reduce el área o cambia el zoom. En un 429 respeta `Retry-After`. Un 503 de estadísticas exige revisar base y tiempos de consulta. La caché no sirve si falla la comprobación de identidad.
3. Distingue la hora de cálculo de la de actualización de pantalla. Las lecturas son independientes. Observa [aciertos, cargas e invalidación](observability.md#caché-del-panel-municipal) y reproduce con el [ensayo aislado](../k6/README.md#caché-del-panel-municipal) antes de ajustar capacidad o TTL.
4. Si necesitas aislar la caché, arranca el proceso municipal con `DASHBOARD_CACHE_ENABLED=false`. No reinicies desarrollo para diagnosticar datos que quieras conservar. El arranque de desarrollo renueva sus volúmenes. Comprueba el estado de las publicaciones pendientes tras cada parada.

## Configuración y diagnóstico

Arranca `./scripts/run.ps1 -Mode integration -Build -Seed`. Las [reglas de envío](architecture.md#entrega-de-eventos) y los [estados de la Outbox](diagrams/auditoria-outbox.mmd) permiten distinguir pendientes del productor, entregas en vuelo y hechos persistidos.

Ejecutar sobre el proyecto integrado de ejemplo, con el vhost de la plantilla. Las consultas excluyen cuerpos y datos de identidad.

~~~powershell
$stack = @('compose','-p','urban-pulse-integration-context','--env-file','scripts/env/compose.env','--env-file','scripts/env/backend.integration.env','--env-file','scripts/env/audit.integration.env','--env-file','scripts/env/urban-context-service.integration.env','--env-file','scripts/env/frontend.test.env','--profile','integration')
docker @stack ps -a
docker @stack exec -T postgres psql -U urbanpulse -d urban-pulse -c "select state, failure_code, count(*), max(attempts), min(recorded_at) from audit_outbox where state <> 'PUBLISHED' group by state, failure_code"
docker @stack exec -T rabbitmq rabbitmqctl list_queues -p urbanpulse name messages_ready messages_unacknowledged consumers
foreach ($group in 'liveness','ingestion','queries') {
    Invoke-WebRequest "http://localhost:8081/actuator/health/$group" -SkipHttpErrorCheck | Select-Object StatusCode,Content
}
~~~

- Si aumenta la antigüedad de pendientes, revisar los registros con `"event":"AUDIT_OUTBOX"`, la conectividad, las credenciales del productor y el enlace de audit.v2. Recuperar el broker y esperar la siguiente reserva. No liberar reservas vigentes ni editar el payload manualmente.
- La salud de ingesta requiere los dos consumidores activos, conexión al broker, consulta SQL, permiso de inserción y modo de escritura. La sonda no inserta filas ni garantiza el próximo commit. Si falta uno, revisar cola, permisos y conexión a la BD. La liveness no depende del backend. Con queries en 503 revisar identidad, clave técnica y conectividad. Volver a consultar una vez recuperado.
- Si el evento `AUDIT_OUTBOX` contiene `"enabled":false`, comprobar el entorno efectivo antes de activar la entrega. `failed` cuenta problemas pendientes actuales. Una vez anotado el éxito, una entrega con varios intentos deja de sumar como fallo activo.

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

## Contexto urbano

Espera a que `context-migrate` termine con código 0 y comprueba ambas sondas. Una base preparada permite trabajar a la ingesta aunque el dominio esté detenido. Las lecturas de negocio necesitan el Bearer y autorización vigente en el dominio. Ante 503, comprueba la sonda local, el canal privado, la clave de contexto, la hora y el identificador de petición. No registres cabeceras, credenciales ni enlaces temporales del proveedor. Una respuesta 403 del dominio por clave técnica incorrecta tampoco autoriza la lectura.

Con una cuenta de diagnóstico en la base de contexto, comprueba la antigüedad de cada lote confirmado y el último resultado, incluida una interrupción. Un conjunto sin publicar puede tener ejecuciones fallidas.

```sql
SELECT id, item_count, now() - checked_at AS since_check, now() - published_at AS since_change
FROM urban_context.datasets ORDER BY id;

SELECT DISTINCT ON (dataset_id) dataset_id, id, result, item_count, retired_count,
       started_at, coalesce(finished_at, now()) - started_at AS duration, error_code
FROM urban_context.ingestion_runs ORDER BY dataset_id, id DESC;

SELECT id, synced_at, failures, retry_at, lease IS NOT NULL AS reserved
FROM urban_context.stations ORDER BY id;
```

El programador revisa turnos cada 30 segundos. Si falla un conjunto, conserva la versión anterior y reintenta a los 15 minutos por defecto. Si se interrumpe, el siguiente proceso puede reclamar el turno tras cinco minutos. Comprueba licencia, recursos, tamaño, recuento y CRS antes de repetir. No borres la fila de coordinación. En el laboratorio usa `./scripts/run.ps1 -Mode integration -Action ingest` y compara resultados. La misma acción en desarrollo usa las fuentes configuradas y puede contactar con el portal real.

Ante una incidencia de AEMET, distingue el instante de medida de la última sincronización. Comprueba `fallback`, `stale`, el circuito por estación y el plazo de reintento. Los filtros históricos consultan el almacén local. Si el proveedor falla y no hay observaciones utilizables, la lectura que requiere refresco devuelve 503. Revisa cuota, disponibilidad y configuración antes de volver a probar una vez vencida la pausa. [Política de refresco](../urban-context-service/README.md#tiempo-observado).

Para restaurar, detener ambas unidades, preservar el volumen y recuperar una copia en una base independiente con roles y extensión compatibles. Verificar Alembic, recuentos, privilegios, identidades, geometrías, vigencia y observaciones antes de cambiar el destino. [Transición sin pérdida](../urban-context-service/README.md#transición-del-catálogo).
