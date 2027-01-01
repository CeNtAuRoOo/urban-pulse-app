# Observabilidad local

Empieza por la pregunta que quieres responder. Un usuario ve el tiempo del cliente. El servidor mide su propio trabajo y los procesos de fondo pueden seguir trabajando después de enviar la respuesta.

| Pregunta | Dónde empezar | Qué contrastar |
| --- | --- | --- |
| ¿El proceso responde y está preparado? | [Servicios](http://127.0.0.1:3000/d/up-overview) y [destinos](http://127.0.0.1:9090/targets) de Prometheus | [Sondas funcionales](operations.md#arranque-y-disponibilidad), estado del contenedor y últimos errores |
| ¿Qué ruta o fase se ha retrasado? | [p95 por ruta](#consultas-de-diagnóstico), [Java](http://127.0.0.1:3000/d/up-java) y [Contexto](http://127.0.0.1:3000/d/up-context) | La vista Java agrupa la latencia HTTP por servicio. Compara fases, permisos delegados y pool |
| ¿Por qué no aparece el historial? | [Outbox](http://127.0.0.1:3000/d/up-events) y [Auditoría](http://127.0.0.1:3000/d/up-audit) | Reserva, confirmación, persistencia, cuarentena y autorización actual |
| ¿Qué ha visto el cliente bajo carga? | Dashboard `k6 · Carga del cliente` de la sesión | [Informes k6](../k6/README.md#interpretar-la-salida) y [mediciones locales](testing.md#observabilidad-y-rendimiento) |

[Decisión técnica](adr/ADR-021-observabilidad-local.md) · [Diagrama](diagrams/sistema-observabilidad.mmd) · [Seguridad](../SECURITY.md) · [Configuración de Compose](../compose.observability.yaml).

## Arranque reproducible

Desde la raíz con PowerShell 7 y Docker local en modo Linux. Usa una sesión sin variables `CONTEXT_*` exportadas. Reserva los puertos de [integración](development.md#procedencia-de-la-configuración) y de los dos visores. El siguiente ejemplo usa solo datos de demostración, Mailpit y el catálogo `demo`. El almacenamiento externo y la clave de AEMET están desactivados.

```powershell
./scripts/run.ps1 -Mode integration -Action config -Seed -Observability
./scripts/run.ps1 -Mode integration -Build -Seed -Observability
./scripts/run.ps1 -Mode integration -Action status -Observability
./scripts/run.ps1 -Mode integration -Action logs -Service backend -NoFollow
```

1. Espera la salida con código 0 de las tareas de preparación y la disponibilidad de las API. El seed puede terminar antes de que auditoría haya guardado todos los eventos.
2. En [Prometheus](http://127.0.0.1:9090/targets) comprueba los cuatro destinos del trabajo `urbanpulse`. La [configuración](../observability/prometheus/prometheus.yml) consulta cada 5 s con un límite de 4 s. Usa `up{job="urbanpulse"}` en el explorador. Un 1 indica recogida correcta (`OK` en Grafana), un 0 un intento fallido (`Error`). Un proceso excluido del perfil no tiene objetivo.
3. Entra en [Grafana](http://127.0.0.1:3000/d/up-overview) con la cuenta local de ejemplo `urbanpulse` y la contraseña `solo-local`. La carpeta **UrbanPulse** contiene los [dashboards provisionados](../observability/grafana/dashboards). El selector superior conserva el intervalo al cambiar de vista. La fuente `Prometheus` apunta a `http://prometheus:9090` dentro del proyecto.
4. Genera tráfico con los [recorridos de prueba](testing.md) o añade `-Web` al arranque integrado. Espera varias recogidas para obtener tasas. Selecciona proceso, fase o conjunto donde esté disponible. La escala inicial es de 15 minutos, 30 para contexto y 10 para carga. Consulta también el intervalo del suceso si ya no está en la ventana.
5. Para comprobar un turno de ingesta, ejecuta `./scripts/run.ps1 -Mode integration -Action ingest -LogLevel DEBUG`. Observa su salida directa y, en el siguiente ciclo, el estado persistido en Contexto. Una versión repetida actualiza la última comprobación y mantiene la fecha de publicación.

El arranque habitual no necesita visores. Para cambiar el nivel de un conjunto integrado que ya tiene datos y volver al estado inicial, ejecuta los comandos de forma sucesiva, dejando que los servicios arranquen entre pasos.

```powershell
./scripts/run.ps1 -Mode integration -Observability -LogLevel DEBUG
./scripts/run.ps1 -Mode integration -Action logs -Service audit-service
# Ctrl+C detiene el seguimiento.
./scripts/run.ps1 -Mode integration -Observability -LogLevel INFO
./scripts/run.ps1 -Mode integration -Action stop -Observability
./scripts/run.ps1 -Mode integration
./scripts/run.ps1 -Mode integration -Action stop
```

`up` puede recrear procesos, interrumpir peticiones y reiniciar contadores. Repite `-Web` si necesitas el cliente. Para otra instalación sintética añade el mismo `-IntegrationProject up-context-<sufijo>` a cada orden, con 8–32 letras minúsculas o dígitos. Los puertos se comparten entre proyectos por defecto.

| Entorno | Objetivos y vistas | Persistencia |
| --- | --- | --- |
| `dev` y `backend` | Los cuatro procesos mediante los alias de desarrollo. `backend` omite Expo | **Cada arranque renueva los datos del dominio, auditoría y RabbitMQ**, incluso al cambiar el nivel. Conserva contexto, Prometheus y Grafana |
| `integration` | Dominio, auditoría, contexto y programador. Seis vistas, incluida la de [caché del panel](#caché-del-panel-municipal) | Volúmenes propios de `urban-pulse-integration-context` o del proyecto elegido |
| `audit` | Solo `audit-service-fixture:8081`. Servicios, Java y Auditoría. El doble de identidad queda fuera de las series | Proyecto `urban-pulse-audit` |
| `test.ps1 -Target independent` | Prueba automatizada con doble, sin visores | Laboratorio efímero |
| `k6.ps1 -Observability` | Solo `backend:8080` y `audit-service-lab:8181`. Sustituye la vista de Contexto por k6 | Puertos, red y volúmenes desechables por sesión. Conserva informes locales |

### Puertos, credenciales y retención

- Usa `PROMETHEUS_PORT` y `GRAFANA_PORT` en la sesión de PowerShell para cambiar 9090 y 3000 si hay conflicto. El script imprime las direcciones efectivas. Ambos se publican en `127.0.0.1`. Prometheus local permite consultas sin usuario. Solo es adecuado para una máquina de confianza. Grafana exige autenticación y desactiva el registro y el acceso anónimo.
- `GRAFANA_USER` y `GRAFANA_PASSWORD` en [compose.env](../scripts/env/compose.env) son valores de ejemplo. Puedes sustituirlos en el entorno **antes de crear el volumen**. La cuenta se guarda en SQLite. Cambiar una variable no restablece una cuenta existente. No uses contraseñas externas ni expongas estos puertos en otra interfaz.
- Cada `up -Observability` genera 32 bytes aleatorios en `URBANPULSE_METRICS_TOKEN`. Solo los procesos observados y Prometheus reciben la clave. El recolector crea un archivo interno con permisos restringidos y utiliza una única cabecera `Authorization: Scrape <clave>`. No copies el secreto a comandos, ficheros, capturas ni incidencias. Quien administra Docker puede inspeccionar la configuración efectiva. Usa `-Action config` para validarla sin imprimirla.
- Java atiende `GET /actuator/prometheus`. FastAPI atiende `GET /metrics`. El programador expone `GET /metrics` en el puerto interno 9091 sin publicarlo. No hay sesión de aplicación asociada. Un Bearer, una clave de delegación o una cabecera repetida no autorizan la recogida. La clave operativa tampoco autoriza operaciones de negocio. Los contratos OpenAPI permanecen separados.
- En arranque directo, suministra una clave operativa independiente de 64 caracteres hexadecimales en minúsculas solo cuando se necesite. Sin una clave válida, Java y FastAPI deniegan el acceso y el programador no abre el listener. `once` nunca lo abre. El arranque ordinario con el script desactiva la recogida y detiene los visores del proyecto.
- Los volúmenes `prometheus-data` y `grafana-data` pertenecen al proyecto de Compose. La base de series tiene límites de **7 días y 512 MB**. Prometheus elimina bloques antiguos cuando alcanza un límite. El espacio real puede ser mayor por la escritura en curso y el registro de recuperación. El límite no incluye la base de Grafana ni los registros de Docker. En desarrollo distingue la hora del último seed antes de interpretar el histórico.

### Parada y limpieza selectiva

`-Action stop` detiene todo el proyecto conservando los volúmenes. Para interrumpir solo la recogida y el visor en el ejemplo integrado, ejecuta

```powershell
$project = 'urban-pulse-integration-context'
docker compose -p $project -f compose.yaml -f compose.observability.yaml --profile integration --env-file scripts/env/compose.env --env-file scripts/env/backend.integration.env --env-file scripts/env/audit.integration.env --env-file scripts/env/urban-context-service.integration.env --env-file scripts/env/frontend.test.env stop prometheus grafana
```

Repite el comando con `start prometheus grafana` para reanudar los mismos contenedores. Si recreaste la aplicación sin recogida, utiliza el arranque completo con `-Observability` para coordinar la clave. No hay recuperación retroactiva de las muestras que faltan.

Si el equipo decide **descartar el histórico local y la cuenta de Grafana**, comprueba primero el nombre del proyecto en `-Action status` y revisa ambos volúmenes. En el ejemplo, la salida de `docker volume inspect --format '{{.Name}} {{json .Labels}}' "${project}_prometheus-data" "${project}_grafana-data"` debe identificar ese proyecto y los dos nombres lógicos. Tras detener solo los visores, sustituye en la orden anterior `stop prometheus grafana` por `rm -f prometheus grafana`. Elimina exclusivamente los dos volúmenes verificados con `docker volume rm "${project}_prometheus-data" "${project}_grafana-data"`. Si la propiedad no está clara o hay otros consumidores, conserva los recursos. Evita `down -v` y las limpiezas globales. La sesión de carga gestiona su propia retirada.

## Registros JSON

Las aplicaciones escriben una línea JSON por registro en consola. Java usa SLF4J, Logback y el formato Logstash de Spring Boot. Python usa `logging`, `python-json-logger` y un `ContextVar` por petición. Ambos formateadores seleccionan explícitamente los campos de los eventos propios. Los servicios no crean ficheros ni conectan con un colector. Grafana consulta métricas. Los mensajes de Docker, Maven, las migraciones, el seed y otras herramientas pueden tener su propio formato.

| Campo | Significado |
| --- | --- |
| `@timestamp`, `level`, `service`, `logger_name`, `message` | Instante UTC, gravedad, proceso, origen y descripción segura. Java escribe `WARN` y Python `WARNING`. Los avisos ajenos pueden conservar solo origen, nivel, tipo y un mensaje genérico |
| `event` | Código estable. Por ejemplo `SERVICE_READY`, `HTTP_ERROR`, `AUDIT_OUTBOX`, `AUDIT_QUARANTINED`, `weather_failure` o `published` |
| `requestId` | UUID de correlación HTTP generado por el servidor. La delegación autenticada puede compartirlo con el dominio. Un error anterior al controlador puede carecer de ruta resuelta |
| `route`, `status`, `durationMs`, `operation`, `outcome` | Plantilla o `UNKNOWN`, estado numérico, tiempo en milisegundos, fase y resultado cuando proceden |
| `eventId`, `incidentId`, `reportId` | UUID del hecho, del expediente municipal y del aviso ciudadano. El mismo evento puede entregarse varias veces. La correlación AMQP de una reserva cambia en el siguiente intento |
| `objectId`, `referenced`, `verification` | UUID aleatorio de la fotografía y resultado de la comprobación si el commit es incierto. No se registra la ruta del objeto. [Procedimiento de conciliación](design-docs/DD-008-almacenamiento-imagenes.md) |
| `dataset`, `runId`, `count`, `retired` | Conjunto del manifiesto, número persistido del turno, elementos y bajas. No es el identificador de un escenario de k6 |
| `attempt`, `reason`, `exceptionType`, `causeType` | Número de intento, código acotado y tipo de error si está disponible. Se excluyen el texto libre del error y las trazas que pudieran incluir datos |

En **INFO** se registran el ciclo de vida, los errores HTTP, los fallos de dependencias, los cambios de estado relevantes, los reintentos y recuperaciones. Una inserción ordinaria de auditoría o una lectura correcta no produce una línea INFO por solicitud. En **DEBUG** aparecen plantillas y tiempos de solicitudes, decisiones delegadas, puesta en Outbox, consumo, fases internas de contexto e inicio de turnos. Una solicitud puede generar un resultado HTTP y un diagnóstico de la dependencia. Para contar solicitudes usa los contadores HTTP.

- `-LogLevel INFO` o `-LogLevel DEBUG` prevalece en la invocación sobre `URBANPULSE_LOG_LEVEL` y los ajustes de cada proceso. `-Debug` de PowerShell no controla los servidores.
- Sin esa opción, Compose usa `URBANPULSE_LOG_LEVEL` si está definida. En su defecto aplica `BACKEND_LOG_LEVEL`, `AUDIT_LOG_LEVEL` y `CONTEXT_LOG_LEVEL`. `INGEST_LOG_LEVEL` permite sustituir el nivel de contexto solo para el programador. El valor inicial es INFO. En ejecución directa usa la variable del servicio y, para ambos procesos Python, `CONTEXT_LOG_LEVEL`. No actives el debug de los frameworks, SQL, HTTPX o los protocolos de transporte.
- `-Service` admite `backend`, `audit-service`, `urban-context-service`, `context-ingest`, `prometheus` y `grafana`. El script resuelve los alias, omite el prefijo de Compose al seleccionar un servicio y devuelve sus 100 últimas líneas. `-NoFollow` evita quedarse siguiendo la salida. Los dos visores tienen formato propio.

### Seguir una petición y su evento

Para un caso sintético se puede provocar una denegación sin enviar secretos. La API de contexto intentará validar el Bearer de prueba en el dominio. Busca el identificador que devolvió el servidor, disponible también en los problemas HTTP. Los identificadores de correlación no son credenciales.

```powershell
$sample = Invoke-WebRequest http://127.0.0.1:8083/api/v1/datasets -SkipHttpErrorCheck -Headers @{ Authorization = 'Bearer valor-sintetico-invalido' }
$requestId = $sample.Headers['X-UrbanPulse-Request-Id'] | Select-Object -First 1
function Get-UrbanPulseLogEntries {
    foreach ($service in 'urban-context-service','backend','audit-service') {
        ./scripts/run.ps1 -Mode integration -Action logs -Service $service -NoFollow |
            Where-Object { $_ -like '{*' } | ConvertFrom-Json
    }
}
$entries = Get-UrbanPulseLogEntries
$entries | Where-Object requestId -EQ $requestId |
    Sort-Object { [DateTimeOffset]$_.'@timestamp' } | Format-Table '@timestamp',service,level,event,route,status,outcome,durationMs
$entries | Where-Object level -In 'WARN','WARNING','ERROR' |
    Format-Table -AutoSize service,event,reason,attempt
$entries | Where-Object event -EQ 'AUDIT_OUTBOX' |
    Format-Table -AutoSize '@timestamp',pending,failed,oldestSeconds
```

Tras crear un reporte sintético con DEBUG, localiza sus dos hechos si se abrió también una incidencia. `AUDIT_STAGED` registra la preparación dentro de la transacción. La prueba del commit se obtiene de la base. Para seguir el transporte, usa el `eventId` de cada hecho y el `incidentId` común.

```powershell
$entries = Get-UrbanPulseLogEntries
$staged = $entries | Where-Object event -EQ 'AUDIT_STAGED' | Select-Object -Last 1
if ($staged) {
    $entries | Where-Object { $_.eventId -eq $staged.eventId } |
        Format-List '@timestamp',service,event,incidentId,reportId,eventId,attempt,inserted
}
```

Para otra ventana, reutiliza `$stack` de [operación](operations.md#configuración-y-diagnóstico) con `docker @stack logs --since 15m --no-log-prefix backend audit-service urban-context-service context-ingest`. En una terminal compartida limita los campos antes de mostrar resultados. El filtrado no recupera registros rotados ni un DEBUG que estaba desactivado. No copies cuerpos, direcciones, coordenadas, consultas, credenciales ni enlaces firmados. La consulta del historial está sujeta a la autorización vigente aunque queden registros de diagnóstico.

## Referencia de indicadores

Prometheus añade `job="urbanpulse"`, `instance` y `service` durante la recogida. El nombre del proceso coincide con la consola. Las series enviadas por k6 llevan `run` y se consultan por separado. [Objetivos integrados](../observability/prometheus/stack.json) · [Auditoría con doble](../observability/prometheus/audit.json) · [Laboratorio](../observability/prometheus/lab.json).

Un **contador** acumula sucesos en el proceso y puede reiniciarse. Aplica `rate` antes de sumar tasas o `increase` para estimar incrementos en una ventana. Un **gauge** describe una muestra puntual. No sumes muestras de una cola como si fuesen entregas. Un **histograma** de duración exporta `_count` (número de observaciones), `_sum` (segundos) y `_bucket` (contador acumulado hasta el límite `le`). Los nombres base de histogramas de las tablas se completan con esos sufijos. En Java también aparece `_max`, un máximo de ventana que no es un percentil. Python puede publicar `_created`, instante de creación del instrumento.

### HTTP y recursos

| Serie | Tipo y unidad | Interpretación |
| --- | --- | --- |
| `up`, `scrape_duration_seconds` | Gauges de Prometheus, 0/1 y s | Éxito y duración de la última recogida por objetivo |
| `http_server_requests_seconds` | Histograma de Micrometer, s | `method` del catálogo HTTP o `UNKNOWN`, `uri` de MVC, `status` y categorías del servidor. Excluye las sondas resueltas y Actuator. Las respuestas anteriores al controlador pueden quedar en `UNKNOWN` y una ruta inexistente en `/**` |
| `urbanpulse_http_server_requests_seconds` | Histograma de FastAPI, s | `method`, `uri` de la ruta o `UNKNOWN` y `status`. Desde la entrada hasta obtener la respuesta, sin salud ni recogida. Los métodos no previstos se agrupan como `OTHER` |
| `jvm_memory_used_bytes`, `jvm_memory_max_bytes` | Gauges, bytes | Áreas `heap` y `nonheap` por `id`. Puede no haber límite conocido. El uso de la JVM no incluye toda la memoria del contenedor |
| `jvm_gc_pause_seconds_count` y `jvm_gc_pause_seconds_sum` | Contadores de pausas y segundos | Frecuencia y tiempo de pausa observado del GC. Conserva el proceso al agrupar |
| `process_cpu_usage` y `process_cpu_time_ns_total` | Gauge de fracción y contador de ns | JVM. La vista global convierte la tasa del segundo a segundos de CPU por segundo transcurrido |
| `hikaricp_connections_active`, `hikaricp_connections_pending`, `hikaricp_connections_max` | Gauges de conexiones, hilos y conexiones | Ambos servicios Java, incluido el pool propio de auditoría. Las series aparecen al utilizar la primera conexión. En el perfil `audit`, una consulta a `/actuator/health/queries` basta para inicializarlo. Compara uso y capacidad por `pool` y revisa esperas sostenidas |
| `rabbitmq_connections`, `rabbitmq_channels`, `rabbitmq_published_total`, `rabbitmq_consumed_total` | Gauges de conexiones y canales, contadores de mensajes | Cliente AMQP donde esté activo. Para saber lo que queda en la cola consulta [RabbitMQ](operations.md#configuración-y-diagnóstico) |
| `process_cpu_seconds_total`, `process_resident_memory_bytes` | Contador de s y gauge de bytes | Procesos Python en Linux. Una tasa de CPU de 1 equivale al trabajo de un núcleo. El conjunto residente incluye memoria distinta de la gestionada por Python |
| `process_start_time_seconds` | Gauge, instante Unix en s | Permite reconocer un reinicio antes de comparar contadores del mismo destino |

La plantilla y el estado HTTP distinguen registro, autenticación, verificación, invitaciones, usuarios, perfiles, organización, catálogos, reportes, incidencias, revisión, prioridad, asignaciones y trabajo técnico. Para rechazos previos al controlador consulta también estados sin plantilla. Investiga 409 o 412 junto con la precondición de versión, y 429 con los límites de la operación. Los filtros y listados se miden por ruta sin segmentar por usuario, rol, página, coordenadas ni UUID.

### Fases internas

`urbanpulse_operation_seconds` es un histograma en segundos con `operation` y `outcome`. Mide con reloj monotónico. Los resultados genéricos `success` y `failure` significan retorno normal o excepción del tramo. Un 404 tras una consulta sin filas es compatible con una consulta SQL correcta. No sumes tramos anidados para reconstruir el total HTTP.

| Proceso | Operaciones | Alcance |
| --- | --- | --- |
| Dominio | `dashboard_query` | Cálculo completo de las estadísticas en PostgreSQL. Incluye la proyección a DTO. No se ejecuta en un acierto |
| Dominio | `map_query`, `duplicate_candidates` | Consultas de mapa y candidatos espaciales. La decisión municipal y la respuesta final se ven en HTTP |
| Dominio | `image_sanitize`, `storage_upload`, `storage_download`, `storage_compensation` | Recodificación y llamadas de almacenamiento en los flujos de fotografías. Un PUT o commit incierto exige [conciliación](design-docs/DD-008-almacenamiento-imagenes.md) |
| Dominio | `smtp_send` | Envío mediante JavaMail. Las advertencias distinguen verificación e invitación. La confirmación del proveedor no acredita la lectura del correo |
| Dominio | `broker_confirm` | Desde el intento de envío hasta `ack`, `nack`, `unroutable`, `interrupted`, `uncertain` o `transport`. Las devoluciones y la espera agotada no son confirmaciones |
| Auditoría | `audit_persist` | Intento de escritura con resultado `inserted`, `duplicate` o `failure`. Un duplicado idéntico no añade otra fila |
| Auditoría | `authorize_audit`, `authorize_history` | Autorización inicial y revalidación por el dominio, incluida la comprobación de la respuesta. `success`, `denied` o `unavailable` |
| Auditoría | `audit_query`, `history_query` | Consulta y proyección local. Un cambio posterior de permisos puede impedir devolver el resultado |
| API de contexto | `authorize_context` | Consulta HTTP de identidad y validación. Un rechazo funcional se diferencia de una dependencia no disponible |
| API de contexto | `collection`, `nearby`, `asset`, `area_lookup`, `directory`, `dataset`, `stations`, `station_state`, `observations` | Consulta local desde la adquisición de conexión hasta las filas. Los fallos de dominio distinguen `denied`, `rejected` y `unavailable` de una excepción técnica `failure` |
| API de contexto | `aemet_fetch` | Intento de refresco del proveedor con las descargas, validación y esperas internas. La decisión de usar datos locales se cuenta aparte |

Las dos llamadas delegadas usan clientes configurados por la aplicación. La medición explícita cubre la decisión completa, no presupone una serie HTTP de cliente autoconfigurada. Las rutas de autorización internas del dominio se cuentan aparte del tráfico público. Los histogramas usan límites fijos más próximos entre sí en las latencias bajas. Los límites de `management.metrics.distribution.slo` son cortes de distribución, no compromisos de calidad.

### Entrega de eventos

| Serie | Tipo y unidad | Interpretación |
| --- | --- | --- |
| `urbanpulse_outbox_enabled` | Gauge, 0/1 | Configuración del publicador. Sigue habiendo observación de la tabla cuando el transporte está deshabilitado |
| `urbanpulse_outbox_pending`, `urbanpulse_outbox_failed` | Gauges, filas | Pendientes y reservas en curso, y el subconjunto con un fallo anterior. La segunda cifra ya está incluida en la primera |
| `urbanpulse_outbox_oldest_seconds` | Gauge, s | Desde el menor `recorded_at` pendiente hasta la muestra SQL. Vale cero con la cola vacía |
| `urbanpulse_outbox_transitions_total` | Contador por `outcome` | `published` en el primer intento, `recovered` en uno posterior, `retry` si se aplazó, `lease_lost` si cambió el propietario y `local_failure` si falló la actualización local |
| `urbanpulse_audit_retries_total` | Contador de intentos | Reintentos locales de persistencia posteriores al primero en una entrega. Una reentrega de RabbitMQ inicia otro ciclo |
| `urbanpulse_audit_quarantined_total` | Contador por `reason` | Decisiones de rechazo sin reencolar por contrato inválido, versión en otra cola, colisión de UUID, agotamiento o interrupción. Verifica la llegada a la DLQ en el broker |
| `urbanpulse_audit_context_changes_total` | Contador por `outcome` | `retry` al repetir la lectura con otro contexto válido y `rejected` cuando vuelve a cambiar |

La tarea del dominio reutiliza `OutboxStore.metrics()` sobre los hechos sin publicar. Toma una muestra al arrancar y espera 60 s entre lecturas por defecto, 5 s con el fichero de observabilidad. El endpoint de exportación lee memoria. La falta de una muestra válida produce `NaN`, no una cola vacía. Una publicación puede salir de la cola entre muestras. Los contadores de transporte, las decisiones de cuarentena y los reintentos permiten distinguir estos casos de la ausencia de actividad.

### Contexto y publicación

| Serie | Tipo y unidad | Interpretación |
| --- | --- | --- |
| `urbanpulse_weather_decisions_total` | Contador por `outcome` | `fresh` reutiliza datos dentro del TTL. `synced` y `recovered` indican sincronización. `provider_failure` indica que se registró un fallo y se fijó una pausa. Si cambió el propietario, `lease_lost` evita atribuirle esa transición. `cooldown`, `circuit_open` y `lease_timeout` distinguen pausa, circuito abierto y espera agotada |
| `urbanpulse_weather_reads_total` | Contador por `outcome` | `local` incluye lecturas históricas explícitas y las servidas tras sincronizar. `fallback` usa histórico tras degradación. `unavailable` indica que tampoco hay histórico utilizable |
| `urbanpulse_download_attempts_total` | Contador por `provider` y `outcome` | Cada intento de descarga de `aemet` o `catalog`. Distingue `success`, `rate_limit`, `transient`, `network` y `failure`. Un refresco puede necesitar varias descargas o fallar antes de iniciar la primera |
| `urbanpulse_ingestion_run_seconds` | Histograma, s, por `dataset` y `outcome` | Tiempo desde la concesión del turno hasta terminar el intento. `published` y `unchanged` requieren confirmar la transacción. `failed` incluye un fallo de persistencia aunque no se pueda cerrar la fila del turno |
| `urbanpulse_ingestion_items_total`, `urbanpulse_ingestion_retired_total` | Contadores de elementos por `dataset` | Filas comprobadas con éxito, incluidas versiones idénticas, y bajas confirmadas |
| `urbanpulse_ingestion_last_result` | Gauge por `dataset` y `result` | Un 1 identifica el resultado vigente entre `running`, `failed`, `interrupted` y `ok`. Sin turno conocido el valor es `NaN` |
| `urbanpulse_ingestion_started_timestamp_seconds`, `urbanpulse_ingestion_last_duration_seconds` | Gauges por `dataset`, instante Unix en s y s | Inicio y tiempo entre marcas persistidas del último turno. No hay duración cerrada si el turno sigue abierto |
| `urbanpulse_ingestion_checked_timestamp_seconds`, `urbanpulse_ingestion_published_timestamp_seconds` | Gauges por `dataset`, instante Unix en s | Última comprobación correcta y última versión nueva. La diferencia entre ambas marcas no implica un error |
| `urbanpulse_ingestion_dataset_items` | Gauge de elementos por `dataset` | Tamaño de la versión publicada. Permanece estable cuando se rechaza una actualización |

El programador lee la última fila por conjunto seleccionado mediante el índice `runs_latest` y los metadatos de `datasets`. Lo hace una vez por vuelta de programación con un presupuesto de 4 s y una espera de hasta 30 s entre vueltas. No consulta la base por scrape. Las ejecuciones largas pueden retrasar la muestra. Sin acceso a los datos se publica `NaN` y se registra `METRICS_UNAVAILABLE`.

Los gauges anteriores incorporan `once` y sobreviven a un reinicio a través de PostgreSQL. Los contadores e histogramas del programador solo incluyen lo observado en ese proceso. Un intento puntual puede quedar sustituido por otro antes de la siguiente recogida. Consulta su salida y `urban_context.ingestion_runs` para reconstruir la secuencia. En la vista de Contexto puede no haber turnos acumulados después de un reinicio si el conjunto sigue dentro de plazo.

## Consultas de diagnóstico

En Prometheus ejecuta cada expresión por separado. En Grafana el intervalo de cálculo se adapta a la ventana. Primero revisa `up` y las sondas. Después compara la misma franja horaria y la misma instalación.

**Latencia y errores.** La primera consulta estima el p95 por proceso, método y ruta pública resuelta. Para agregar por servicio conserva solo `service` y `le` en la agrupación. La segunda incluye rechazos anteriores al controlador. Para p50 o p99 cambia 0.95 por 0.50 o 0.99. El límite superior de cada cubo reduce la precisión, en especial con pocas muestras. No calcules percentiles a partir del promedio.

```promql
histogram_quantile(0.95,
  sum by (service, method, uri, le) (
    rate({__name__=~"(urbanpulse_)?http_server_requests_seconds_bucket",job="urbanpulse",uri=~"/api/v1/.*"}[2m])
  )
)
```

```promql
sum by (service, status) (
  rate({__name__=~"(urbanpulse_)?http_server_requests_seconds_count",job="urbanpulse",status=~"[45].."}[2m])
)
```

**Duración de las fases.** Contrasta los tramos internos con la ruta correspondiente en esos mismos minutos. Un retraso de autorización afecta a varias lecturas. El coste de la consulta local se mide por separado.

```promql
histogram_quantile(0.95,
  sum by (service, operation, le) (
    rate(urbanpulse_operation_seconds_bucket{job="urbanpulse"}[2m])
  )
)
```

**Sondeo y escritura local.** `AUDIT_PUBLISHER_UNAVAILABLE` indica la primera reserva fallida de una interrupción. `AUDIT_PUBLISHER_RECOVERED` indica que se ha podido volver a consultar la tabla, aunque no hubiera entregas. Si aparece `AUDIT_LOCAL_FAILURE`, comprueba la fase `AFTER_ACK` o `RETRY` y la fila correspondiente. Un fallo de escritura local tras la confirmación del broker puede provocar una reentrega con el mismo UUID.

**Retraso del historial.** Comprueba `urbanpulse_outbox_enabled`, `urbanpulse_outbox_pending`, `urbanpulse_outbox_failed` y `urbanpulse_outbox_oldest_seconds`. Si las reservas se aplazan, localiza `AUDIT_PUBLISH_RETRY` por `eventId`. Tras la recuperación busca `AUDIT_PUBLISH_RECOVERED` y la inserción o deduplicación en auditoría. Compara los dos almacenes antes de cerrar el diagnóstico.

```promql
sum by (operation, outcome) (
  increase(urbanpulse_operation_seconds_count{operation=~"broker_confirm|audit_persist"}[5m])
)
```

**Autorización y tiempo.** Si `queries` cae con `ingestion` sana, revisa la autorización del lector. Si falla el dominio, contexto también puede devolver 503 con su PostGIS accesible. Un fallo de AEMET con `fallback` puede devolver 200. Comprueba los campos de frescura de la respuesta y las decisiones de refresco.

```promql
sum by (service, operation, outcome) (
  rate(urbanpulse_operation_seconds_count{operation=~"authorize_.*|aemet_fetch"}[2m])
)
```

**Antigüedad del catálogo.** El conjunto sintético no varía de una pasada a otra. Compara el resultado de la expresión con el tiempo desde `urbanpulse_ingestion_published_timestamp_seconds` y el estado del último turno.

```promql
time() - urbanpulse_ingestion_checked_timestamp_seconds{dataset="demo"}
```

**Si faltan datos.** Verifica el proyecto, los objetivos esperados, el servicio seleccionado y el intervalo. En un intervalo sin muestras, Servicios indica `No data`. Un 403 en la recogida suele indicar una clave ausente o descoordinada. En integración vuelve a levantar la pila completa con `-Observability`. Si la fuente de Grafana falla, comprueba los contenedores y la dirección interna de Prometheus. Tras un reinicio pueden aparecer huecos o la última muestra de la instancia anterior hasta que Prometheus la descarte.

**Cuándo interpretar un cero.** Un histograma sin observaciones no permite estimar una latencia. Una tasa requiere dos muestras. En Servicios, la fracción de 5xx necesita tráfico público. Sin serie de error se estima cero sobre ese tráfico. Si una serie 5xx solo tiene una muestra, la gráfica deja un hueco. La primera petición puede quedar fuera de la tasa por falta de una lectura anterior. Consulta el contador y los registros para identificarla.

### Indicadores de k6

Los siguientes nombres solo existen en el receptor de la [sesión monitorizada](../k6/README.md#monitorización-en-directo). `run` identifica un ensayo del plan, como `base-1`. Cada sesión dispone de su propio almacén. `traffic="nominal"` excluye las comprobaciones previas y el diagnóstico. Los nombres de petición utilizan una operación o plantilla estable.

| Serie | Tipo y unidad | Interpretación |
| --- | --- | --- |
| `k6_http_reqs_total` | Contador, peticiones | Recuento por ensayo y operación. La tasa necesita dos envíos. Puede haber un único valor en un smoke |
| `k6_http_req_duration_p50`, `k6_http_req_duration_p95`, `k6_http_req_duration_p99` | Gauges, s | Percentiles acumulados por serie desde el inicio del ensayo. No se suman ni promedian. El informe local calcula en ms sobre las muestras y omite percentiles insuficientes |
| `k6_http_req_failed_rate` | Gauge, fracción | La vista muestra la peor fracción de fallo entre las series elegidas, respetando los códigos esperados |
| `k6_checks_rate` | Gauge, fracción | Menor fracción de éxito de los checks del ensayo. Los checks conjuntos de auditoría no pertenecen a una única operación |
| `k6_vus` | Gauge, usuarios virtuales | Última muestra del generador en cada intervalo de la gráfica. Una iteración muy corta puede terminar antes de la primera |

El dashboard muestra una línea por ensayo. Los totales y el caudal combinan las operaciones seleccionadas. En cada gráfica de duración se muestra el mayor valor del percentil indicado entre las series seleccionadas de cada ensayo. El mayor p50 y el mayor p99 pueden pertenecer a operaciones distintas. Para comparar la misma lectura, elige por ejemplo `base-1` y `base-2` en **Ensayo** y `history` en **Operación**. Consulta los valores por serie en Prometheus con la expresión siguiente. Los gráficos de usuarios virtuales y checks se refieren al ensayo completo.

```promql
k6_http_req_duration_p95{run=~"base-1|base-2",traffic="nominal",operation="history"}
```

La duración HTTP de k6 incluye el envío, la espera y la recepción del cliente. El recuento y los percentiles pueden conservar el último valor tras finalizar el ensayo durante la ventana de búsqueda de Prometheus. Comprueba los usuarios virtuales y la tasa para distinguir la actividad reciente. El servidor mide sus solicitudes, incluidas las de preparación dentro de la ventana, y contabiliza por separado las internas. No sumes ambos tráficos. Las [evidencias locales](testing.md#observabilidad-y-rendimiento) indican qué comparaciones son válidas.

## Caché del panel municipal

Con `-Observability`, abre [Panel municipal · Caché y consultas](http://127.0.0.1:3000/d/up-dashboard) en el entorno integrado o usa la dirección efímera que imprime [k6](../k6/README.md#caché-del-panel-municipal). En Grafana está en la carpeta **UrbanPulse**. Su [definición](../observability/grafana/dashboards/domain/dashboard.json) se provisiona con las vistas del dominio. Los visores son opcionales. Los mismos contadores se registran en Micrometer cuando el puerto de métricas está protegido y sin recolector.

| Variable del backend | Valor inicial | Límites y efecto |
| --- | --- | --- |
| `DASHBOARD_CACHE_ENABLED` | `true` | `false` obliga a calcular cada consulta |
| `DASHBOARD_CACHE_CAPACITY` | 128 | De 1 a 1.024 claves por proceso, incluidas las generaciones antiguas |
| `DASHBOARD_CACHE_TTL_SECONDS` | 30 | De 1 a 120 segundos desde la carga. Los aciertos no prolongan la vida |

Los límites se validan en el arranque. `urbanpulse_dashboard_cache_total{result}` cuenta `hit`, `miss` y `bypass` por lectura autorizada. Este último incluye caché desactivada y ámbitos no globales. `invalidation` cuenta los avances de generación tras confirmar una transacción con hechos municipales. `eviction` recoge retiradas automáticas por tamaño o caducidad. `urbanpulse_dashboard_cache_size` estima las entradas residentes, incluidas las obsoletas hasta su mantenimiento. Las series pueden no existir hasta el primer evento. Calcula la proporción de aciertos sobre `hit + miss`, sin contar omisiones, invalidaciones ni expulsiones.

`urbanpulse_operation_seconds_count{operation="dashboard_query"}` contabiliza cargas por `outcome`, con valores `success` y `failure`. Varios fallos de búsqueda concurrentes sobre la misma clave pueden compartir un cálculo. El histograma de esta fase mide la carga y la serie HTTP de `/api/v1/analytics/statistics` incluye la autorización y serialización. El servidor evita etiquetar por cuenta, selección o coordenadas. Cada reinicio vacía la caché y reinicia sus contadores. Los resultados reproducibles se calculan sobre una ventana por proceso.
