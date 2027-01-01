# Estrategia de pruebas

Las [instrucciones de ejecución](../scripts/README.md) y los [requisitos del entorno](../backend/README.md) se comparten con la CI. Los ensayos locales usan cuentas sintéticas y recursos desechables.

| Alcance | Ejecución | Evidencia esperada |
| --- | --- | --- |
| Unitarias, MVC y API | `test.ps1 -Target all -Unit` | Reglas de negocio, permisos, validación y errores. Surefire en Java y pytest sin PostGIS en contexto |
| Persistencia e integración | `test.ps1 -Target all -Integration` | PostgreSQL, PostGIS y RabbitMQ en Testcontainers para Java con Failsafe. PostGIS desechable y pytest en contexto |
| Contratos | `openapi.ps1 -Context -Validate` y `events.ps1 -Check` | Tres API públicas, contrato interno, ejemplos, dos versiones AMQP y sincronización de clases |
| Utilidades | `test.ps1 -Target tools` | Selección de laboratorio, conciliación, cuarentena, destinos de recogida, paneles y copias de la licencia |
| Cliente | `npm test` desde `frontend/` | Cliente HTTP, permisos y formularios con datos simulados |
| Rendimiento | [Baterías k6](../k6/README.md) | Checks, muestras y latencias por operación en un proyecto aislado. [Caché del panel](../k6/README.md#caché-del-panel-municipal) con la misma imagen municipal |

La [evaluación del panel](#panel-municipal-y-caché-del-31122026) compara los mismos indicadores con y sin caché. La [comparación de rendimiento anterior](#observabilidad-y-rendimiento) separa las mediciones del cliente de la actividad de los servicios. Las [pruebas del cliente](#cliente-expo) distinguen los dobles aislados de los recorridos que escriben en el laboratorio integrado.

En local puedes añadir `-Docker` a cualquiera de los dos comandos de pruebas Java para ejecutar Maven y el JDK en Docker. Los informes quedan en `target/surefire-reports` y `target/failsafe-reports` del módulo correspondiente. Para reproducir la secuencia completa sigue la [guía del backend](../backend/README.md).

Cada módulo Java guarda los valores de prueba en `src/test/resources/application-test.properties`. Las direcciones y puertos de los contenedores los aporta `@DynamicPropertySource`. Los perfiles de [proveedores externos](../backend/README.md#pruebas-externas-excluidas) quedan fuera de la CI ordinaria.

## Cliente Expo

En PowerShell 7, desde la raíz y en una sesión de prueba, usa Node 24, el lockfile y los tres orígenes públicos de [frontend.test.env](../scripts/env/frontend.test.env). Las pruebas leen los demás datos sintéticos en Node. Mantén esas variables fuera del proceso de Expo.

```powershell
$env:EXPO_NO_DOTENV = '1'
$env:EXPO_NO_TELEMETRY = '1'
Get-Content scripts/env/frontend.test.env | Where-Object { $_ -like 'EXPO_PUBLIC_*' } | ForEach-Object {
    $nombre, $valor = $_ -split '=', 2
    [Environment]::SetEnvironmentVariable($nombre, $valor, 'Process')
}
Push-Location frontend
npm ci
npm test
npx tsc --noEmit
npm run lint
npx expo install --check
npx expo export --platform web
npm audit
npm audit --omit=dev
Pop-Location
```

`npm test` comprueba la copia local de Leaflet, el contorno provincial y los avisos de licencia, y ejecuta las pruebas de Node de los servicios, permisos, formularios y recorridos con datos simulados. El panel añade pruebas de acceso acumulado, pertenencia vigente y periodos civiles de hasta 90 días. Para comprobar los paquetes nativos, ejecuta desde `frontend/` el mismo comando de exportación con `--platform android --output-dir "$env:TEMP/urbanpulse-android-test"` y `--platform ios --output-dir "$env:TEMP/urbanpulse-ios-test"`. Usa directorios distintos de la exportación destinada a Nginx. La exportación comprueba Metro y el código de cada plataforma. Las pruebas de permisos, almacenamiento, navegación, ficheros, ubicación y WebView en equipos reales requieren una compilación nativa.

### Laboratorio en navegador

Comprueba en Docker Desktop el proyecto, los puertos libres y los volúmenes según la [guía de ejecución](../scripts/README.md). Utiliza un laboratorio local de uso exclusivo con datos desechables. El modo `integration` conserva los datos entre arranques. En la raíz, ejecuta `./scripts/run.ps1 -Mode integration -Seed -Web -Build`. Espera al final del seed, a la primera publicación de `demo` y al envío de la Outbox inicial. Comprueba las sondas de las tres API y abre [Expo](http://localhost:8888). Se necesita Chrome instalado para Playwright o un ejecutable compatible indicado en `CHROME_EXECUTABLE`.

| Desde `frontend/` | Alcance |
| --- | --- |
| `npm run test:integration` | Usa el cliente HTTP contra los tres servidores y Mailpit. Comprueba CORS, identidad, permisos, las nueve operaciones de contexto, ausencia del catálogo en el dominio, invitaciones, ETag, eventos y estadísticas. Contrasta agregados, página y mapa del panel con el ámbito del operador y el del técnico. |
| `npm run test:browser` | Abre la aplicación en Chrome. Recorre las cuentas, la revisión, el trabajo individual y colectivo, los conflictos, la privacidad, el mapa, los activos y la auditoría. [El recorrido del panel](../frontend/scripts/browser-dashboard.cjs) verifica el inicio por perfil, el rechazo por URL, los filtros, el zoom, el detalle y el cambio de cuenta. Comprueba peticiones, teclado, tamaños y accesibilidad con axe. La ubicación del navegador se controla en la prueba. |
| `npm run test:isolated` | Intercepta las tres API en el navegador y bloquea los demás destinos externos. Prueba respuestas de error, pérdida de acceso, conflictos, caducidad, fotografías y límites del mapa con dobles. Simula errores parciales del panel y el fallo del callejero. Comprueba los borradores al usar Atrás y Adelante y al recuperar la conexión. Solo necesita la web local con los orígenes sintéticos. |

Las dos primeras baterías **escriben datos**. [El control de entorno](../frontend/scripts/test-lab.cjs) verifica el proyecto integrado, los servicios y el seed antes de comenzar. El límite de accesos por IP o cuenta se comparte entre baterías y recorridos a mano. Si llega un 429, respeta `Retry-After` antes de repetir la prueba. El almacén de objetos permanece deshabilitado. Las pruebas de fotografías con dobles y el tratamiento del fallo real del almacén no acreditan una subida a un proveedor. Para repetir los recorridos a mano, consulta [Desarrollo](development.md#recorridos-del-cliente). Al terminar, detén el laboratorio con `./scripts/run.ps1 -Mode integration -Seed -Web -Action stop` desde la raíz.

## Verificación automática

- `./scripts/test.ps1 -Target independent` comprueba permisos, ingesta y recuperación con el doble HTTP. Usa puertos de loopback libres y un identificador nuevo por envío.
- `./scripts/test.ps1 -Target e2e` comprueba las dos imágenes optimizadas, JWT, permisos, Outbox, entrega, reintentos y disponibilidad. Añade `-Seed` para cargar dos veces la población sintética y contrastar el marcador de idempotencia.

El [lanzador](../tools/integration/lab.mjs) usa el perfil `lab` de [Compose](../compose.yaml). Comprueba contexto Docker, variables resueltas y ausencia de recursos previos. Construye los dos artefactos, valida sus etiquetas de catálogo, inicia un proyecto de uso único y confirma imágenes, red, volúmenes, puertos y conexiones SQL efectivas. Expone dos puertos aleatorios de API en loopback. La [variante de k6 con observabilidad](../k6/README.md#monitorización-en-directo) reserva dos más para los visores. El lector escucha en 8181 dentro del laboratorio para comprobar que la sonda respeta `PORT`. El SMTP termina en Mailpit y el endpoint S3 queda inactivo.

El [E2E](../tools/integration/integration-e2e.mjs) carga identidades mínimas en una base vacía. Con `-Seed` sustituye esa preparación por dos ejecuciones del seed completo y comprueba su idempotencia. Interrumpe el broker, reinicia el dominio, detiene el consumidor y prueba ingesta sin autorización disponible. Simula una reentrega cambiando el estado de publicación de hechos sintéticos ya confirmados. Comprueba la respuesta de las sondas ante la pérdida y recuperación del PostgreSQL municipal. Estas operaciones mutativas se limitan al proyecto efímero.

La [conciliación](../tools/integration/reconcile.mjs) compara la cantidad y el SHA-256 de los cuerpos ordenados por UUID. Normaliza instantes y nulos opcionales y excluye metadatos de transporte y recepción. El ensayo contrasta también cada pareja de hechos de alta, reentrega sin segunda inserción, permisos, CORS, contexto y correlación HTTP. Al salir, el lanzador comprueba la pertenencia de recursos antes de retirarlos. Una interrupción externa puede dejar recursos que requieren identificación y revisión antes de su retirada.

## Panel municipal y caché del 31/12/2026

Pruebas locales sobre `aaaadb2e4ee4757b54c2aa1fc2d9395019188ab5` con los cambios de la rama del panel sin confirmar. Se utilizaron Windows, PowerShell 7, Node 24.22.3, npm 11.19.1 y Docker Desktop con motor Linux. Los nombres de scripts se refieren a [scripts/](../scripts/README.md) desde la raíz. Los comandos del cliente se ejecutaron en `frontend/`.

### Servidores y pruebas con bases desechables

`./scripts/test.ps1 -Docker` terminó correctamente. Se contrastaron los resúmenes de Maven con los XML generados en esta ejecución. Se excluyeron cinco informes antiguos del catálogo que ya se había trasladado a Python.

| Servicio | Surefire | Failsafe | Fallos / errores / omitidas |
| --- | ---: | ---: | ---: |
| Dominio, perfil `postgres-it` | 218 en 45 informes | 316 en 20 informes | 0 / 0 / 0 |
| Auditoría, perfil `integration` | 36 en 5 informes | 44 en 1 informe | 0 / 0 / 0 |

El dominio incluyó las cuatro pruebas de `StatisticsCacheTest` y cuatro recorridos del panel entre las 90 pruebas de `ProcessingPostgresIT`. Cubren la caché tras un cambio confirmado y tras rollback, bajas de equipo, nueva autorización, sustitución y fin de asignación, pérdida de rol con la caché caliente, absorción, primera resolución tras reapertura, los dos cambios de hora y filtros combinados. También pasaron los 22 casos de `MapPostgresIT` y los cinco de `MapPerformancePostgresIT`. Se corrigieron un constructor de prueba desactualizado y coordenadas de prueba fuera del contorno provincial antes de la ejecución completa.

Javadoc terminó con `-Ddoclint=all` en ambos servicios. Tras completar once descripciones se repitió `mvn -o -B -ntp clean javadoc:javadoc -Ddoclint=all` en el contenedor Maven del dominio. Quedaron avisos por constructores implícitos (51 en dominio y 8 en auditoría), incluidos los de clases con constructor generado por Lombok. La nueva imagen de dominio repitió las 218 pruebas de Surefire.

Contexto pasó 113 pruebas de pytest con PostGIS, lint y formato de 29 ficheros. La construcción de su imagen de pruebas incluye el control del paquete fuente y del wheel con `check_distribution.py`.

### Contratos, cliente y entrega eventual

| Comprobación local | Resultado |
| --- | --- |
| `openapi.ps1 -Context -Validate`, `openapi.ps1` y `events.ps1 -Check` | FastAPI y JSON versionado coincidentes. Redocly validó las cuatro fuentes y los dos bundles. Pasaron 10 pruebas de contratos y eventos. Una copia sin derivados ni dependencias instaladas produjo los mismos YAML. Se abrió ReDoc sin recursos remotos |
| `openapi.ps1 -Swagger` y Chrome | En 127.0.0.1:8890, `Try it out` en estadísticas dio 401 sin token y 200 autorizado en 8080. También 200 en `/audit-events` de 8081 y `/api/v1/datasets` de 8083. Cambio de contrato sin heredar autorización, almacenamiento web vacío, rutas fuera de la lista permitida con 404 y puerto cerrado al terminar |
| `run.ps1 -Action config` | Ocho configuraciones en una copia con los entornos sintéticos de CI. Modos `dev`, `backend`, `audit` e `integration`, sin visores y con `-Observability -LogLevel DEBUG`. Integración con `-Seed -Web` |
| `test.ps1 -Target independent` | Autorización delegada, reinicio, recepción sin identidad y recuperación con doble HTTP |
| `test.ps1 -Target e2e` | Repetición con las imágenes finales y las identidades mínimas de CI. Alta sin broker, reentrega, parada y recuperación del consumidor, del dominio y de PostgreSQL. Se conciliaron 2 y 4 eventos sin duplicados |
| `test.ps1 -Target e2e -Seed` | Dos cargas idempotentes, historial delegado con 1.000 destinos, interrupciones y reentrega. Ejecución anterior al ajuste de cierre ordenado. Conciliación de cantidad y SHA-256 con 11.572, 11.574 y 11.576 eventos |
| `test.ps1 -Target tools` y `diagrams.ps1` | 33 pruebas de Node y 6 de Python. Se generaron 25 SVG y se inspeccionaron visualmente las ocho vistas modificadas, incluida la secuencia del panel |
| `k6.ps1 -Suite offline` y `k6.ps1 -Suite binary` | 95 pruebas sin carga y 3 con el binario de CI y respuestas sintéticas. Incluyen variación del orden de propiedades y cambios semánticos |
| `npm ci`, `npm test`, `npx tsc --noEmit`, `npm run lint` y `npx expo install --check` | 48 pruebas de Node sin omisiones, tipos, reglas del cliente y compatibilidad del SDK correctos. Los [avisos de npm](../SECURITY.md) se revisaron aparte |
| `npx expo export --platform all --max-workers 2` y [Dockerfile](../frontend/Dockerfile) | Bundles web, Android e iOS. Imagen final construida con tres orígenes HTTPS de prueba. En un contenedor sin red externa, `nginx -t` correcto y `GET /dashboard` devolvió el mismo HTML que `index.html`. Sin `.env` ni consola Swagger |
| `npm run test:integration` | 16 grupos contra las tres API y Mailpit. En un contraste adicional con los esquemas del bundle se validaron 24 respuestas de los tres recursos, con y sin filtros. Se comprobaron 12 denegaciones 403 sin resultados para ciudadanía y auditoría |
| `npm run test:browser` | 17 grupos en Chrome con API reales. Seis perfiles, ámbitos, zoom, detalle y vuelta, paginación, fechas, cambio de cuenta, teclado y axe. Inspección a 360, 390, 768 y 1.440 px. Después de los recorridos y la integración se conciliaron 11.724 eventos |
| `npm run test:isolated` | 12 grupos con dobles. Incluyen falta de permiso, datos no disponibles, 422, 429, 503 y fallo de teselas. Sin tráfico al callejero |

La exportación de JavaScript no acredita la compilación ni la ejecución en dispositivos. Sin emulador Android, simulador de iOS ni dispositivos disponibles en esta sesión de Windows. Tampoco se verificaron proveedores de correo, almacenamiento, callejero o datos externos, despliegue en AWS ni los jobs remotos de CI.

En esta máquina la web llegó a agotar la memoria al solapar laboratorios. También hubo un 429 tras repetir inicios de sesión y una lectura de historial antes de terminar la publicación del seed. Se aisló la ejecución, se dejó conciliar la cola y se repitieron los recorridos completos sin cambiar las cuotas ni rebajar las aserciones. Al reproducir, deja que termine la entrega inicial antes de ensayar la auditoría. Los datos no están disponibles en ambos servicios de forma simultánea.

### Regresión k6

Se ejecutó `./scripts/k6.ps1 -Suite` con los argumentos de la tabla. Los tres laboratorios partieron de 11.572 eventos conciliados. En cada uno se verificaron los tres efectos adicionales de las escrituras. Se conservan las [referencias históricas](#observabilidad-y-rendimiento) por separado.

| Argumentos | Peticiones | Comprobaciones | Fallidas |
| --- | ---: | ---: | ---: |
| `smoke` | 52 | 197 | 0 |
| `acceptance` | 6.173 | 26.381 | 0 |
| `acceptance -Observability` | 6.172 | 26.377 | 0 |

El smoke valida el funcionamiento. Cada aceptación incluye tres series de 2.000 lecturas, la llegada programada (121 y 120 peticiones respectivamente), las lecturas de comprobación y cinco peticiones del recorrido de escritura (un alta, una corrección y tres lecturas). El primer arranque sin visores se interrumpió al esperar a RabbitMQ antes de emitir carga. Se repitió en un proyecto nuevo.

### Comparación del agregado municipal

**Hipótesis.** En consultas globales repetidas, evitar la agrupación en PostgreSQL debería reducir la latencia manteniendo la comprobación de permisos. Se ejecutó `./scripts/k6.ps1 -Suite dashboard -Observability` con el [procedimiento reproducible](../k6/README.md#caché-del-panel-municipal). k6 2.4.0 en Windows amd64, motor Docker 29.10.1 Linux con 16 CPU visibles y 3.961.159.680 bytes de memoria. Una instancia municipal, capacidad 128 entradas, caducidad 30 s.

La sesión `2026-12-31T17-27-20.613Z` de `k6/results/` utilizó la misma imagen (`sha256:fad0d5308746…`), PostgreSQL y datos en ambos modos. Tras dos cargas idempotentes se conciliaron 11.572 eventos. Un operador virtual alternó sin pausa cuatro selecciones sobre 9.999 incidencias de 10.000 reportes. Se recreó solo el proceso municipal, primero sin caché y luego con ella. La base siguió caliente. Los resúmenes locales `cache-off.summary.json` y `cache-on.summary.json` conservan la identidad completa de la imagen, las muestras y los contadores. Los artefactos se excluyen de Git.

| Medida | Desactivada | Activada |
| --- | ---: | ---: |
| Primer recorrido, media de 4 lecturas en ms | 46,892 | 40,555 |
| Calentamiento, media de 20 lecturas en ms | 25,866 | 11,225 |
| 300 lecturas posteriores, p50 en ms | 20,080 | 7,973 |
| p95 en ms | 33,806 | 12,504 |
| p99 en ms | 44,187 | 13,623 |
| Caudal de las 324 peticiones en peticiones/s | 45,433 | 100,110 |
| Aciertos / fallos de búsqueda / omisiones | 0 / 0 / 324 | 320 / 4 / 0 |
| Cálculos correctos del agregado / entradas al final | 324 / 0 | 4 / 4 |
| Comprobaciones superadas / fallidas | 1.296 / 0 | 1.296 / 0 |

Las medias iniciales se obtuvieron de `http_req_duration` con tráfico nominal y las etiquetas `cold` y `warmup`. Los percentiles corresponden solo a `statistics`. Hubo cero fallos HTTP, semánticos o iteraciones descartadas. Prometheus midió 325 peticiones públicas por ventana contando también la comprobación del perfil. El contraste posterior excluyó la hora de cálculo, conservó el orden de las series y verificó los agregados, totales paginados, ámbito técnico y mapa. La Outbox conservó su tamaño.

**Resultado.** En esta secuencia se evitaron 320 de 324 cálculos (98,77 %) y el p95 bajó un 63,0 %. `dashboard_query.success` cuenta cargas de la consulta agregada. Las consultas de autorización siguen ejecutándose en los aciertos. La reducción de cargas se verificó con Micrometer y con las pruebas del repositorio simulado. Las cuatro expresiones de la vista `up-dashboard` provisionada en Grafana devolvieron series en Prometheus en ambas fases. La inspección de la muestra de registros de dominio y auditoría no detectó tokens ni datos personales.

En otra comprobación, `EXPLAIN (ANALYZE, BUFFERS)` de la [consulta global](../backend/src/main/java/es/grupo18/urbanpulse/incidents/repository/StatisticsRepository.java) sin filtros recorrió `incidents` una vez (9.999 filas, 155 aciertos de búfer compartido en ese nodo). Planificación de 6,969 ms y ejecución de 27,080 ms. La cohorte completa requiere leer todas las filas elegibles. Ese plan no justifica un índice nuevo.

**Límites.** Una serie por modo, orden fijo, sin escrituras concurrentes, sin saturación, con solo cuatro claves y una ventana inferior al TTL. El arranque, la compilación de la JVM y el estado de PostgreSQL pueden influir. La muestra fría es demasiado pequeña para atribuir diferencias a la caché. Los valores no estiman capacidad en producción ni cubren múltiples réplicas. Las [pruebas de caché](../backend/src/test/java/es/grupo18/urbanpulse/incidents/service/StatisticsCacheTest.java) cubren caducidad, evicción, fallos y concurrencia por separado.

Se descartaron ejecuciones interrumpidas durante la preparación y un primer ensayo en el que el comparador dependía del orden de las propiedades JSON. Se corrigió esa comparación y se probó con el binario que una variación de valores continúa provocando el fallo. La tabla recoge solo la ejecución completa posterior.

## Observabilidad y rendimiento

### Diseño del ensayo

La comparación se limita al cambio de observabilidad sobre `c583d942946c55135b34eb07ed71a69daf2e38b6`. La [referencia del 20 de diciembre](../k6/README.md#línea-base-local) se conserva por separado. Procede de otra revisión anterior a la extracción de contexto.

El generador y el motor de contenedores compartieron un equipo Windows 11 con Intel Core i7-1260P y 8 GB de RAM. Docker Desktop usó el motor Linux 29.10.1 con 16 CPU lógicas y 3.961.159.680 bytes de memoria asignada, Compose 5.8.1, PowerShell 7.7.0, Node 24.22.3 y k6 2.4.0 para Windows. Cada proyecto nuevo parte de 10.000 reportes, 9.999 incidencias y 11.572 eventos conciliados tras dos ejecuciones del seed. El laboratorio solo levanta dominio, auditoría y sus dependencias. El nivel de aplicación de las mediciones es INFO.

Para reproducir el ensayo usa la [misma batería](../k6/README.md#qué-se-exige) sobre la revisión de referencia y sobre el código instrumentado. Ejecuta las órdenes de una en una. Conserva `k6/results/<sesión>/index.csv`, los resúmenes y los informes fuera de Git.

```powershell
# En la base sin instrumentar
./scripts/k6.ps1 -Suite acceptance

# En la misma máquina con la instrumentación
./scripts/k6.ps1 -Suite acceptance
./scripts/k6.ps1 -Suite acceptance -Observability
```

La comparación usa las duraciones de `http_req_duration` del JSON, solo con `traffic=nominal`. El [cálculo](../k6/measure.mjs) interpola entre las muestras consecutivas de la posición `(n − 1) × p` en la serie ordenada desde cero. Para cada operación se publican p95 y p99 con al menos 100 muestras. En series pequeñas el p99 depende de muy pocos valores. El caudal incluye las pausas de las iteraciones y excluye la preparación del laboratorio.

`base-1` y `base-2` repiten la misma mezcla ciudadana. `management` usa la de operador. Los tres ensayos reparten 200 iteraciones por cada uno de los 10 usuarios virtuales con pausas de 0,5 s. `arrival` programa cuatro llegadas por segundo durante 30 s. Las pruebas breves comprueban lecturas, permisos, mapa, tramitación, duplicados y escritura, sin estimar percentiles sobre sus escasas muestras.

### Resultados locales de aceptación

Los identificadores corresponden a los directorios locales en UTC. La referencia se tomó sin cambios locales. Las otras sesiones usaron los cambios de esta rama sin confirmar. Se repitió la aceptación monitorizada al detectar picos en la primera serie y se hizo una tercera pasada para comprobar la leyenda y los colores al filtrar los ensayos. Se conservan las cinco mediciones. Todas pasaron los 11 ensayos con los mismos umbrales.

| Condición | Sesión en `k6/results/` | Peticiones nominales | Checks | Fallos | Descartes |
| --- | --- | ---: | ---: | ---: | ---: |
| Referencia | `2026-12-29T21-47-28.659Z` | 6.172 | 26.377 | 0 | 0 |
| Instrumentado sin visores | `2026-12-30T16-43-24.299Z` | 6.173 | 26.381 | 0 | 0 |
| Visores 1 | `2026-12-30T16-54-44.656Z` | 6.171 | 26.373 | 0 | 0 |
| Visores 2 | `2026-12-30T17-09-00.918Z` | 6.171 | 26.373 | 0 | 0 |
| Visores 3 | `2026-12-30T22-07-00.442Z` | 6.173 | 26.381 | 0 | 0 |

No hubo respuestas inesperadas ni fallos semánticos. Los rechazos previstos forman parte de las comprobaciones de permisos. El alta y la corrección llevaron el conjunto a 10.001 reportes y 11.575 eventos conciliados por cantidad y SHA-256. En los dos `smoke` independientes, sin y con visores, se verificaron 52 peticiones y 197 checks en cada uno.

Se excluyeron dos intentos incompletos. El primero se interrumpió durante `management` y se repitió la referencia completa antes de instrumentar. En el primer `smoke` con visores pasaron los 37 checks de `citizen`, pero el lanzador no pudo confirmar la ventana de recogida. Se corrigió el [uso de `timestamp`](../k6/observability.mjs) para comprobar la hora de la muestra original de `up` y se repitió el `smoke` completo. Los ficheros parciales se conservan fuera de Git.

**Caudal en peticiones/s.** La serie abierta exige al menos 120 iteraciones sin descartes. Cuando difieren los tamaños de muestra se indican en el mismo orden que las columnas. Cada llegada adicional aporta una petición y cuatro checks. También varía el número de lecturas de historial necesarias tras la escritura. El alta y la corrección se ejecutaron una sola vez en cada sesión. Se conservan todas las muestras.

| Ensayo | Peticiones | Referencia | Instrumentado | Visores 1 | Visores 2 | Visores 3 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| base-1 | 2000 | 19,383 | 19,412 | 19,212 | 19,373 | 19,232 |
| base-2 | 2000 | 19,497 | 19,518 | 19,443 | 19,474 | 19,437 |
| management | 2000 | 19,481 | 19,482 | 19,427 | 19,461 | 19,463 |
| arrival | 120 / 121 / 120 / 120 / 121 | 4,032 | 4,032 | 4,031 | 4,031 | 4,031 |

**Latencia de cliente en ms.** Cada par indica p95 / p99. El historial incluye la autorización en el dominio y la lectura de auditoría.

| Ensayo y operación | n | Referencia | Instrumentado | Visores 1 | Visores 2 | Visores 3 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| base-1 · mine | 800 | 19,076 / 59,164 | 19,084 / 32,781 | 31,474 / 121,689 | 21,509 / 71,978 | 31,323 / 94,654 |
| base-1 · detail | 600 | 19,617 / 29,043 | 19,233 / 34,892 | 28,569 / 100,312 | 20,088 / 44,336 | 31,638 / 74,403 |
| base-1 · history | 300 | 42,782 / 47,667 | 42,377 / 53,347 | 72,267 / 147,346 | 51,595 / 81,112 | 62,121 / 101,609 |
| base-1 · categories | 200 | 13,493 / 17,025 | 14,437 / 23,032 | 21,092 / 110,711 | 13,299 / 44,019 | 15,495 / 37,382 |
| base-1 · departments | 100 | 14,967 / 21,633 | 11,660 / 13,527 | 16,362 / 25,462 | 14,098 / 19,188 | 15,483 / 21,543 |
| base-2 · mine | 800 | 15,615 / 23,511 | 13,951 / 18,976 | 16,732 / 34,314 | 16,495 / 23,888 | 15,609 / 32,276 |
| base-2 · detail | 600 | 15,931 / 24,444 | 13,685 / 17,226 | 16,762 / 23,710 | 15,598 / 24,869 | 17,303 / 35,834 |
| base-2 · history | 300 | 31,289 / 41,391 | 28,240 / 34,027 | 35,834 / 60,105 | 31,519 / 44,336 | 32,941 / 44,785 |
| base-2 · categories | 200 | 11,804 / 20,549 | 10,681 / 13,524 | 10,269 / 37,680 | 12,678 / 18,805 | 11,030 / 24,187 |
| base-2 · departments | 100 | 11,737 / 19,351 | 9,473 / 11,708 | 13,037 / 14,966 | 13,096 / 16,528 | 11,760 / 17,455 |
| management · mine | 500 | 13,153 / 18,299 | 11,729 / 17,655 | 14,562 / 29,707 | 12,905 / 27,575 | 12,108 / 19,288 |
| management · detail | 500 | 13,000 / 17,691 | 11,869 / 14,698 | 14,121 / 21,400 | 14,369 / 28,452 | 13,330 / 21,186 |
| management · history | 300 | 30,752 / 37,137 | 30,416 / 40,116 | 36,922 / 54,307 | 33,682 / 50,706 | 36,084 / 49,544 |
| management · categories | 200 | 11,362 / 16,628 | 9,181 / 11,525 | 11,167 / 32,028 | 10,905 / 20,751 | 8,241 / 10,783 |
| management · departments | 100 | 8,680 / 9,252 | 8,385 / 9,850 | 12,189 / 18,408 | 11,339 / 15,132 | 9,699 / 12,417 |
| management · staff_list | 400 | 32,481 / 35,115 | 30,193 / 33,911 | 33,306 / 52,955 | 30,489 / 38,482 | 32,709 / 41,315 |
| arrival · mine | ¹ | 12,853 / 14,173 | 13,135 / 32,564 | 13,025 / 13,957 | 13,345 / 14,324 | 13,126 / 14,296 |

¹ En `arrival` el tamaño de muestra coincide con el número de peticiones indicado en la tabla de caudal.

**Interpretación.** En las 17 comparaciones por operación, sin visores, el p95 cambió entre −3,307 y +0,944 ms respecto de la referencia. El caudal varió como máximo un 0,15 %. Con visores se observaron valores más altos de p99, especialmente al empezar. En `base-1` el p99 del historial fue de 47,667 ms en la referencia y 53,347 ms sin visores. Con los visores activos alcanzó 147,346 ms, 81,112 ms y 101,609 ms. En `base-2` las cinco medidas quedaron entre 34,027 y 60,105 ms.

En `base-1` hubo 1, 0, 30, 1 y 14 peticiones de al menos 100 ms en el orden de la tabla. Ese corte describe los picos observados. Se contrastaron las marcas del JSON de k6 con `scrape_duration_seconds`, `jvm_gc_pause_seconds_sum` y `hikaricp_connections_pending` de los dos servicios.

- En Visores 1 se agruparon varios picos alrededor de las 17:02 UTC. A las 17:02:09 se observaron recogidas de hasta 188 ms en auditoría y 120 ms en el dominio. En Visores 3, 11 de las 14 peticiones lentas terminaron entre las 22:14:23 y las 22:14:28 UTC. Las recogidas alcanzaron 134 ms en auditoría y 65 ms en el dominio en esa serie.
- Se observaron pausas de JVM. Las muestras de HikariCP de `base-1` no mostraron espera. Durante `base-2` en Visores 2 sí se observaron tres hilos en espera en una muestra del dominio. El muestreo cada 5 s puede omitir esperas breves.

El mayor descenso de caudal respecto de la referencia fue del 0,88 % en Visores 1, del 0,12 % en Visores 2 y del 0,78 % en Visores 3. La pausa pesa mucho en las series cerradas. Los datos son compatibles con un coste adicional al monitorizar y con variación de la máquina compartida. Los ensayos se hicieron en serie, en orden fijo, con comprobaciones del visor durante las sesiones monitorizadas. No permiten aislar causas, fijar un SLO ni inferir la capacidad del sistema. Queda repetir la comparación cuando se cierre la arquitectura, con recursos controlados y en el entorno de destino.

### Contraste con el servidor

En las tres sesiones con visores, Remote Write recibió el recuento nominal de cada uno de los 11 ensayos. Los dos destinos de Prometheus eran el dominio y el lector de auditoría del propio proyecto. Las mediciones por proceso proceden de las diferencias entre dos recogidas que encierran cada ensayo. Las medias corresponden a las rutas públicas resueltas del servicio. No incluyen las autorizaciones internas del dominio.

| Ensayo · sesión | Públicas del dominio | Públicas de auditoría | Internas del dominio | Media del dominio (ms) | Media de auditoría (ms) |
| --- | ---: | ---: | ---: | ---: | ---: |
| base-1 · 1 | 1702 | 301 | 602 | 11,34 | 31,98 |
| base-1 · 2 | 1702 | 301 | 602 | 8,71 | 24,87 |
| base-1 · 3 | 1702 | 301 | 602 | 10,68 | 30,37 |
| base-2 · 1 | 1702 | 301 | 602 | 6,85 | 19,87 |
| base-2 · 2 | 1702 | 301 | 602 | 6,95 | 19,34 |
| base-2 · 3 | 1702 | 301 | 602 | 6,85 | 19,68 |
| management · 1 | 1702 | 301 | 602 | 8,54 | 19,84 |
| management · 2 | 1702 | 301 | 602 | 8,61 | 19,91 |
| management · 3 | 1702 | 301 | 602 | 8,25 | 19,10 |
| arrival · 1 | 121 | 0 | 0 | 6,92 | Sin solicitudes |
| arrival · 2 | 121 | 0 | 0 | 7,25 | Sin solicitudes |
| arrival · 3 | 122 | 0 | 0 | 6,87 | Sin solicitudes |

En cada serie cerrada hubo 1.700 lecturas de dominio y 300 de historial en la mezcla nominal. La [preparación de k6](../k6/lib/reads.js) añade perfil, detalle e historial, de ahí las 2.003 lecturas públicas. Las 301 consultas locales de historial coincidieron con 602 autorizaciones correctas, dos por consulta. En la serie abierta solo se añade el perfil. No se observaron 5xx en estas ventanas. Un tiempo de servidor es una media de rutas, mientras que los percentiles anteriores corresponden a operaciones individuales del cliente.

En cada sesión monitorizada, los 34 valores finales de p95 y p99 de Remote Write coincidieron con los resúmenes tras convertir segundos en milisegundos, con diferencias inferiores a 0,001 ms. Se contrastaron intervalos de 5, 10 y 15 minutos y los filtros de ensayo y operación. Por ejemplo, `management` mostró 10 usuarios virtuales y 2.000 peticiones. Al filtrar `mine` quedaron 500 peticiones. En la preparación, las confirmaciones de RabbitMQ, las publicaciones anotadas y las inserciones alcanzaron 11.572 cada una antes de medir. Los contadores se recogen en instantes distintos.

La última preparación ilustra la utilidad de consultar la hora de cada muestra con `timestamp(urbanpulse_outbox_transitions_total{outcome="published"})` y `timestamp(urbanpulse_operation_seconds_count{operation="audit_persist",outcome="inserted"})`. A las 22:10:10,624 UTC del 30 de diciembre, el dominio mostraba 7.379 confirmaciones y otras tantas publicaciones anotadas. La siguiente muestra de auditoría, 395 ms después, ya indicaba 7.400 inserciones. Restar esos valores habría dado un retraso negativo. Tras el vaciado, las muestras de las 22:11:30,624 y las 22:11:31,019 indicaban 11.572 en los tres contadores y cero pendientes. La conciliación por cantidad y contenido de ambas bases verificó la entrega.

Para revisar la tercera ejecución con visores, sustituye la sesión por la tuya si repites el ensayo. Compara los rangos `from` y `through` con las [consultas de diagnóstico](observability.md#consultas-de-diagnóstico) mientras el laboratorio siga activo. Después de la limpieza quedan los informes y el resumen, sin las series de Prometheus.

```powershell
$session = 'k6/results/2026-12-30T22-07-00.442Z'
Import-Csv "$session/index.csv" | Format-Table name,requests,checks,failedChecks,dropped,requestsPerSecond
$run = Get-Content -Raw "$session/management.summary.json" | ConvertFrom-Json
$run.operations | Format-Table name,requests,p95ms,p99ms,httpErrors,invalid
$run.observation.remoteWriteRequests
$run.observation.server.backend
$run.observation.server.'audit-service'
```

### Diagnóstico en integración

Se usó otro proyecto sintético con las [cuatro instancias y la ingesta puntual](observability.md#arranque-reproducible). Se contrastaron el estado en Prometheus, los registros JSON y los datos de las bases. Los ensayos de fallo se hicieron en este proyecto desechable y fuera de la batería de rendimiento.

- **Entrega eventual.** Con el broker detenido, el alta devolvió 201. Quedaron dos hechos pendientes con fallo previo. Una muestra de `urbanpulse_outbox_oldest_seconds` marcó 1,135 s. Tras ocho aplazamientos en total y el retorno del broker, se observaron dos confirmaciones, dos transiciones `recovered` y dos inserciones. Los pendientes y su antigüedad volvieron a cero. La conciliación por cantidad y huella pasó de 11.572 a 11.574 hechos y el historial permitió leer el alta. Al repetir la interrupción tras reconstruir las imágenes, el siguiente par de eventos volvió a entregarse y se conciliaron 11.576 hechos. El ACK por sí solo no habría demostrado la inserción.
- **Base del dominio.** Con PostgreSQL detenido, `liveness` se mantuvo en UP, `readiness` respondió 503 y Prometheus siguió recogiendo el proceso. Los pendientes pasaron a `NaN`. Se registró una sola transición `AUDIT_PUBLISHER_UNAVAILABLE` y otra `AUDIT_PUBLISHER_RECOVERED`. Al recuperarse la base, la sonda volvió a UP y la muestra de filas pendientes volvió a cero.
- **Coste de las muestras.** En esta base sintética, `EXPLAIN (ANALYZE, BUFFERS)` de la consulta periódica usó `audit_outbox_pending_idx` con 11.574 filas ya publicadas. El último turno de `demo` se leyó mediante `runs_latest` y un límite de una fila. La aplicación ejecuta estas consultas periódicamente, con independencia del tráfico HTTP y de la frecuencia de recogida de Prometheus.
- **Autorización.** Al detener el dominio, las consultas protegidas de auditoría y contexto devolvieron 503. Las fases `authorize_audit` y `authorize_context` registraron `unavailable`. Ambas volvieron a 200 al recuperar el dominio. Las peticiones concurrentes rechazadas conservaron identificadores diferentes y compartieron el identificador de servidor con la delegación cuando llegó al canal interno autenticado.
- **Contexto.** El conjunto sintético `demo` publicó 25 elementos. Se comprobaron catálogo, proximidad, directorio y estaciones. Repetir `once` conservó la versión y la fecha de publicación y actualizó la comprobación. Con la API de contexto detenida, el programador siguió accesible y expuso el último resultado persistido sin que `once` abriera un puerto. En este proyecto se redujo temporalmente el intervalo a 60 s para observar un turno automático. Comprobó los 25 elementos sin cambios ni bajas en 57,5 ms. La configuración de integración conserva el intervalo diario. Sin clave ni histórico de AEMET se obtuvo 503. Las recuperaciones con histórico, pausas, circuito y errores del proveedor se ejercitan con [dobles](../urban-context-service/tests/test_weather.py).
- **Aislamiento.** Sin credencial operativa o con Bearer no se obtuvieron métricas. La clave operativa tampoco dio acceso a rutas de negocio. La parada de ambos visores permitió seguir consultando los servicios y el arranque posterior recuperó el histórico. El arranque ordinario rechazó la clave anterior.

Para repetir la lectura de los indicadores usa los [ejemplos de PromQL](observability.md) y el filtro de `requestId` de esa guía. Para comprobar fallos de transporte e identidad utiliza en local `./scripts/test.ps1 -Target e2e -Seed` y `./scripts/test.ps1 -Target independent`. Ambos gestionan sus propios proyectos sin visores. Las consultas de contexto son una comprobación funcional separada de la carga de lectura de k6.

### Regresión del cambio de observabilidad

Comprobaciones locales del 29 y 30 de diciembre de 2026, sobre la base y los cambios sin confirmar indicados en el [diseño del ensayo](#diseño-del-ensayo). No se usaron proveedores reales. Los recuentos se refieren a los informes de la última ejecución correcta de cada módulo.

| Comprobación | Resultado |
| --- | --- |
| `./scripts/test.ps1 -Docker` y repetición con `-Target backend -Docker` | Dominio, 214 pruebas rápidas y 312 de integración. Auditoría, 36 y 44. Sin fallos ni omisiones en esos XML. Los perfiles de proveedores quedan fuera. Javadoc generado con avisos por constructores implícitos |
| Contexto en el mismo comando | 113 pruebas, incluidas 13 de PostGIS. Ruff, migraciones y empaquetado correctos. Se comprobó la licencia en el wheel, la distribución de fuentes y los dos JAR de aplicación |
| `./scripts/test.ps1 -Target tools` y `./scripts/k6.ps1 -Suite offline` | 33 pruebas de Node, 6 de Python y 94 de k6 sin red. La [batería binaria](../k6/README.md) pasó sus dos casos |
| `./scripts/openapi.ps1 -Context -Validate` y `./scripts/events.ps1 -Check` | Cuatro contratos y el agregado del dominio válidos, 9 pruebas de contrato y comprobación de eventos correctas. Se conservan los avisos de licencia de las descripciones OpenAPI |
| `./scripts/test.ps1 -Target independent` | El lector delegó los permisos, recibió eventos con la identidad no disponible y recuperó las consultas tras el reinicio. El proyecto temporal se retiró al terminar |
| `./scripts/test.ps1 -Target e2e` sin seed y con `-Seed` | Tras dos altas y la reentrega, 4 y 11.576 hechos conciliados por cantidad y SHA-256, respectivamente. Se verificaron permisos, correlación y recuperación tras interrumpir el broker, el lector, el dominio y su base |
| `./scripts/diagrams.ps1` | 24 vistas generadas en una copia temporal de las fuentes y verificación de los SVG |

Como comprobación local adicional se usó `promtool test rules` de la imagen de Prometheus. Se evaluaron 157 casos en una configuración temporal. Las 60 expresiones de panel se evaluaron sin series tanto con el filtro general como con un valor de ejemplo. Otros cinco casos cubrieron el porcentaje de 5xx, incluida una primera muestra sin tasa. Los 32 restantes comprobaron los ocho paneles de k6 con dos ensayos, dos operaciones y tráfico de preparación excluido, al combinar los dos filtros. Estas comprobaciones complementan las [pruebas de configuración](../tools/integration/monitoring.test.mjs).

En Grafana se probaron las cinco vistas de integración y la vista de k6 con datos de cada entorno. Las 52 consultas de las primeras y las 8 del generador devolvieron series. Se verificaron los filtros de proceso, fase, conjunto, ensayo y operación. Antes de la escritura final, los diez ensayos de lectura conservaron su color al comparar las gráficas de k6. Se recorrió la vista de Servicios en Chrome a 390, 820 y 1.280 píxeles de ancho. La leyenda del 503 fue legible en las tres anchuras. En la ventana de la interrupción, Contexto indicaba `Error` e Ingesta, `OK`. En una ventana anterior al primer arranque, los siete paneles indicaron `No data`.

El perfil `audit` mostró solo el lector y tres vistas. Se probó el perfil `backend` en una copia sintética con un nombre de proyecto exclusivo y puertos de consulta alternativos. En los dos arranques se recogieron cuatro procesos y se recibieron los 11.572 hechos de la carga de desarrollo. Se verificaron niveles por proceso, rotación de la clave de recogida y conservación del histórico y del catálogo al renovar los datos de demostración. En `dev` y la variante `-Web` se comprobó la configuración de Compose.

La [licencia MIT](../LICENSE) del código propio se verificó por separado. Se mantuvieron intactos los contratos públicos de las API.

## Verificación local de diciembre de 2026

La revisión del 23 al 26 de diciembre (UTC) se realizó en Windows con PowerShell 7, Node 24, Chrome y Docker Desktop con contenedores Linux. Los ensayos usaron credenciales sintéticas de laboratorio.

| Ámbito | Resultado local |
| --- | --- |
| Cliente | Instalación limpia con `npm ci`, verificación de los recursos y sus licencias, 44 pruebas de Node sin omisiones, TypeScript, lint y compatibilidad del SDK correctos. En un contenedor Linux sin red se repitieron la instalación desde la caché de npm, las pruebas, TypeScript, lint y la exportación web. Los [avisos de npm](../SECURITY.md) siguen abiertos. |
| Integración HTTP | 13 grupos superados con los dos orígenes, CORS, Mailpit, ETag y revocación de credenciales. |
| Interfaz web | Los 15 grupos de pruebas en Chrome pasaron con los seis perfiles del seed y una cuenta con permisos acumulados. Se contrastaron respuestas, paginación, historial eventual, conflictos 409 y 412, conservación de borradores al retroceder o avanzar y pérdida del acceso tras resolver. Se revisaron móvil, tableta y escritorio a 360, 375, 390, 768 y 1440 px, ampliación al 200 %, teclado, foco, movimiento reducido y controles automáticos con axe. También se comprobó el ajuste de los filtros de auditoría a 320 px. |
| Distribución web | Se construyó la imagen con dos orígenes HTTPS de prueba. Pasaron `nginx -t`, las rutas profundas, la recarga, gzip y el 404 de recursos ausentes. Se rechazaron orígenes omitidos, HTTP, loopback y una ruta no admitida. Se revisaron los dos orígenes, los avisos de licencia y 31 patrones de secretos y rutas internas en las exportaciones y en la imagen. Para las pruebas de navegador con las API de integración se montó en el mismo Nginx la exportación con orígenes locales en modo de solo lectura. |
| Android e iOS | Se inspeccionaron permisos y configuración, se generó el proyecto Android en una copia desechable y se exportaron ambos paquetes Hermes. No hubo compilación nativa ni pruebas en dispositivo. |
| Servicios | `test.ps1 -Docker` registró 248 unitarias y 350 de integración en dominio y 34 y 43 en auditoría. Los XML de Surefire y Failsafe no registraron errores, fallos ni omisiones. Javadoc terminó con 49 y 8 avisos, respectivamente. Pasaron el ensayo independiente y el integrado con doble carga del seed. Este último concilió 11.576 eventos tras las pruebas de caída y recuperación de servicios. |
| Herramientas y contratos | 27 pruebas de Node, 6 de Python y 7 de contratos y ejemplos superadas. OpenAPI se validó con avisos de licencia de Redocly. La sincronización de eventos fue correcta. |
| k6 | 91 pruebas sin red y 2 con respuestas sintéticas superadas. El smoke integrado completó siete escenarios con 52 peticiones y 197 comprobaciones. Se conciliaron 11.572 eventos antes y 11.575 después. No fue una prueba de carga. |

Al cruzar las respuestas 2xx observadas en los recorridos web con el método y la ruta de OpenAPI, se identificaron 76 de las 84 operaciones municipales y las 4 de auditoría. El recuento distingue operaciones, sin pretender cubrir todas las combinaciones de permisos o parámetros. Las dos listas de fotografías respondieron en el laboratorio. El intento de subir una foto de reporte recibió 503 al faltar el almacén.

En dos ejecuciones de navegador se observó un 422 inesperado al canjear una invitación y un 401 al consultar las categorías después de iniciar sesión. Ambos pasos se completaron en las repeticiones. No se pudo determinar la causa. Al concatenar varios recorridos también se alcanzó el límite de accesos por IP (429).

En los 11 grupos de pruebas aisladas se usaron dobles. Fue el único entorno con respuestas satisfactorias para las ocho operaciones de subida, metadatos individuales, contenido y retirada de fotos de reporte y de trabajo. También se ensayaron con dobles los fallos de lectura al recuperar un borrador, la reanudación tras un 503 con permisos iguales, modificados o revocados, los límites del mapa, la caída del callejero y una ficha de activo con geometría. Con el seed se probaron las consultas de catálogo y proximidad vacías. Las [pruebas nativas y con proveedores](pending.md#f11) siguen pendientes.

## Verificación local del 20/12/2026

En Windows con Docker Desktop, PowerShell 7 y contenedores Linux, se ejecutó `./scripts/test.ps1 -Docker` por módulo con Maven 3.9.16 y Java 25. Se detuvo el entorno de desarrollo para liberar memoria antes de la ejecución final. Los informes XML de ambos módulos registraron cero fallos, errores y omisiones.

| Servicio | Surefire | Failsafe |
| --- | ---: | ---: |
| Backend municipal | 248 | 350 |
| Auditoría | 34 | 43 |

Javadoc terminó con avisos por constructores implícitos. Se superaron las pruebas de herramientas (21 de Node y 6 de Python), las 7 de contratos y ejemplos y las 20 del cliente. También se completaron TypeScript, lint, la exportación web y la generación de OpenAPI y las 20 vistas SVG. Redocly avisó de la ausencia de licencia declarada.

El ensayo independiente y el integrado con `-Seed` terminaron correctamente. Tras dos cargas se conciliaron 11.572 eventos entre la Outbox y el registro de auditoría. Al finalizar las altas y las pruebas de recuperación se conciliaron 11.576. En Chrome se comprobaron el inicio de sesión, los reportes propios, el detalle, el historial y el registro de auditoría con estadísticas y paginación. La sesión excluyó k6 y proveedores externos.

## Evidencia histórica

Los resultados siguientes pertenecen a las entregas indicadas. No acreditan la revisión actual del repositorio.

### Primera entrega del 03/12/2026

El servicio independiente superó 24 unitarias y 25 pruebas de integración. El backend superó 226 unitarias y 234 de integración. Las 509 pruebas distintas incluyeron permisos, idempotencia, persistencia con el backend ausente y recuperación. Se observó un fallo HTTP transitorio que no se reprodujo al repetir la suite. La métrica de mensajes sin confirmar pasó a comprobarse con espera acotada.

En la PR #37 se mantuvo la protección CSRF de las nuevas cadenas de seguridad tras dos avisos altos de CodeQL. La repetición parcial de 280 casos pasó. En aquel registro quedaba pendiente la confirmación de CodeQL.

### Integración del 15/12/2026

| Suite                   | Pruebas | Fallos | Errores | Omitidas |
| ----------------------- | ------: | -----: | ------: | -------: |
| Backend, Surefire       |     227 |      0 |       0 |        0 |
| Backend, Failsafe       |     278 |      0 |       0 |        0 |
| Audit Service, Surefire |      24 |      0 |       0 |        0 |
| Audit Service, Failsafe |      34 |      0 |       0 |        0 |
| Frontend, node:test     |      19 |      0 |       0 |        0 |
| k6 offline, node:test   |      82 |      0 |       0 |        0 |

Los recuentos corresponden al cierre de esa entrega. Se corrigieron pruebas de reversión de invitaciones y de privacidad que dependían del historial municipal anterior. La verificación adicional en Windows confirmó el arranque, las tres sondas de auditoría, la exportación web, el panel y la conciliación. No se enviaron fotografías reales ni se utilizó infraestructura cloud.

## Equivalencia y reglas locales

Antes de retirar el historial se conservaron el contexto, los mensajes y el resultado anterior de [seis casos reales](../audit-service/src/test/resources/history). La prueba parametrizada AuditServiceIT.matchesLegacyHistoryFromRealOperations reproduce los hechos en orden inverso y consulta páginas de dos elementos. Pasaron 6 de 6 casos, con 33 entradas y 13 tipos públicos. Se contrastan totales, orden, instante, tipo, texto público, actor y detalles. El identificador de un cambio de dominio puede diferir del del mensaje. Los empates se resuelven por UUID en cada modelo.

| Escenario de ProcessingPostgresIT                                | Caso conservado          | Qué acredita                                                                       |
| ---------------------------------------------------------------- | ------------------------ | ---------------------------------------------------------------------------------- |
| successiveCorrectionsWithRewoundClock                            | corrections              | Alta y correcciones con reloj atrasado                                             |
| onlyOriginalReporterRespondsAndMultipleRequestsRemainIndependent | information              | Peticiones y respuestas independientes                                             |
| waitingCanBeRejectedWithoutFabricatingResponse                   | rejection                | Rechazo sin respuesta inventada                                                    |
| routingTransferAndLateReportsFollowCurrentDepartment             | transfer y reassociation | Validación, prioridad, primera derivación única, transferencia y asociación tardía |
| stageThreePublicTracking                                         | work                     | Asignación, retirada, inicio, resolución, reapertura y cierre                      |

Las pruebas del servicio aíslan también associatedAt inclusivo, cambio de asociación durante la lectura, permisos revocados, origen eliminado y redacción de identidad y motivos internos. Se ha preservado una referencia funcional anterior al corte. No se conserva un segundo motor de lectura en ejecución.

La decisión needsArchive considera prioridad, derivaciones, comentarios, transiciones, asignaciones y referencias de otros orígenes archivados. ProcessingPostgresIT cubre eliminación provisional, conservación por prioridad y por comentario, efectos correlacionados, bloqueos y traslados concurrentes. Las asignaciones y transiciones se ejercitan en el ciclo de trabajo junto con sus decisiones previas. No se ha fabricado un expediente imposible para aislar cada rama SQL. El archivo y la limpieza de cuentas son decisiones de dominio independientes de la Outbox y de la disponibilidad de Audit Service. UserRepositoryPostgresIT distingue una referencia histórica local de la mera presencia del UUID en un mensaje. Se conservan selección previa al límite, bloqueo, revalidación e integridad referencial.

## Recuperación y entrega

Las pruebas de Outbox cubrieron reversión, reservas concurrentes, confirmación tardía y contenido inmutable. El lector comprobó duplicados, UUID con contenido incompatible, fallos de base y reentrega tras perder el ACK. Con el dominio caído se observó ingesta disponible y consultas en 503. Se reenviaron dos mensajes sintéticos desde la DLQ y quedó una fila por UUID. No se provocó un NACK físico en la herramienta de recuperación.

### Productores por HTTP

El ensayo adicional con ADMIN y AUDITOR verificó una entrada por recurso y acción para las altas de categoría, departamento y equipo, revocación de invitación, desactivación y activación de usuario y alta de adscripción. Se contrastaron actor, correlación y ausencia de correo. Repetir el mismo PATCH no duplicó la activación. La [matriz de productores](events/producers.md) identifica la cobertura por acción.

### Carga y cliente

Con 10.000 reportes se conciliaron 11.572 UUID distintos en ambos almacenes, sin pendientes ni entregas en cuarentena. Repetir la carga conservó el marcador. El smoke de auditoría completó 23 comprobaciones en 16 peticiones. El panel se revisó en Chrome a 360, 390, 768 y 1440 px, incluidos filtros, foco y recuperación del historial. Quedaron fuera los dispositivos físicos y la certificación de accesibilidad. La revisión de npm registró nueve avisos del cliente, uno crítico. Son resultados históricos de ese árbol de dependencias.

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
| RQ-A04    | Consumidores independientes de la autorización                     | Ensayo independiente y E2E municipal                                                                                                  | Ingesta correcta sin backend, consulta 503 y posterior recuperación.                                    |
| RQ-A05    | Build y migraciones separados, salud, métricas de pendientes y DLQ | Ambas suites, parada individual de listeners y reenvío v1/v2                                                                        | Diagnóstico local comprobado. Observabilidad avanzada y alertas pendientes.                             |
| RC-A01    | Servicio y PostgreSQL propios, UUID y paginación                   | Compose, OpenAPI, pruebas de privilegios y de proyección                                                                            | Verificado en desarrollo. Sin acceso SQL al dominio desde Audit Service.                                |
| RC-A02    | Java, Spring, PostgreSQL, RabbitMQ y Expo en desarrollo            | Ambos modos Compose y k6                                                                                                            | Acreditado en local, sin ensayo cloud.                                                                  |

## Contexto urbano

Desde la raíz, ejecuta `./scripts/test.ps1 -Target context -Docker` con Node 24, PowerShell 7 y Docker local. El verificador construye el paquete y la imagen, comprueba Ruff, aplica Alembic sobre PostGIS vacío, confirma la revisión y ejecuta una ingesta sintética puntual. Vuelve a aplicar la migración con datos antes de ejecutar pytest. Antes de limpiar las tablas, pytest contrasta el identificador aleatorio del proyecto de pruebas con el que expone PostgreSQL. `-Unit` excluye PostGIS. `-Integration` selecciona sus casos. El proyecto temporal se retira al terminar. No requiere claves de proveedores. Verifica los cuatro contratos con `./scripts/openapi.ps1 -Validate` y, si usas uv, añade `-Context` para comparar el generado. [Guía del servicio](../urban-context-service/README.md#pruebas-y-diagnóstico).

`ProcessingMigrationPostgresIT` comprueba en el dominio la ausencia de los esquemas `cartografia` y `urban_context`, la extensión PostGIS en `public` y los dos índices GiST para duplicados. `MapPostgresIT` valida las funciones provinciales en un esquema de instalación distinto.

La batería de contexto comprueba el rechazo de credenciales, el contrato HTTP, los filtros, el ámbito del cursor, los límites y la privacidad del catálogo. Prueba geometrías y fronteras, el plan GiST de las consultas de proximidad con y sin origen, publicaciones y retiradas transaccionales, reservas, deduplicación, caídas, reintentos y caducidad en PostgreSQL. CKAN y AEMET usan respuestas controladas. La autorización del dominio se ensaya también en `AuditAccessPostgresIT` y desde el cliente de integración.

En el [laboratorio en navegador](#laboratorio-en-navegador), comprueba `GET /health/ready` en 8083, 25 elementos sintéticos y una segunda ejecución con `./scripts/run.ps1 -Mode integration -Action ingest`. Revisa catálogo, cambio de página, detalle, filtros, conjunto vacío y proximidad en «Activos urbanos». Comprueba que se usa el puerto 8083 y que el dominio no publica esa ruta. La caída y recuperación de contexto se simulan en el navegador aislado. Las pruebas no acreditan el formato actual de un fichero remoto, la cuota de AEMET ni el aprovisionamiento en Neon. Para una prueba externa se requiere autorización, una base aislada y revisar primero procedencia, licencia y límites de la fuente.
