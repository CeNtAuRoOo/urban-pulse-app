# Pruebas locales con Grafana k6

Usa PowerShell 7 desde la raíz. Para medir la API necesitas Node 24, Git, Docker local para Linux, Compose v2 y k6 1.4.2 o 2.4.0 en el PATH. El [lanzador](run.mjs) prepara ambas imágenes y datos sintéticos sin arrancar desarrollo.

| Comando | Alcance |
| --- | --- |
| `./scripts/k6.ps1` | `acceptance` por defecto. Smoke, series de lectura, llegadas y una escritura |
| `./scripts/k6.ps1 -Suite acceptance -Observability` | Aceptación con Remote Write y paneles locales de la sesión |
| `./scripts/k6.ps1 -Suite dashboard -Observability` | Estadísticas sin caché y con caché, contraste funcional y contadores |
| `./scripts/k6.ps1 -Suite smoke` | Contrato y una escritura |
| `./scripts/k6.ps1 -Scenario citizen,audit,map` | Solo las lecturas seleccionadas |
| `./scripts/k6.ps1 -Suite explore` | Las cuatro series exploratorias. Se pueden elegir por separado con `load`, `stress`, `spike` o `soak` |
| `./scripts/k6.ps1 -Suite offline` | Sintaxis y pruebas en memoria con Node |
| `./scripts/k6.ps1 -Suite binary` | Binario k6 en Docker con respuestas sintéticas y sin red |

Usa `-Scenario` para elegir entre `citizen`, `operator`, `audit`, `map`, `processing`, `duplicates`, `base-1`, `base-2`, `management`, `arrival` y `write`. El informe identifica estas sesiones como parciales. La escritura solo se ejecuta si incluyes `write`. Las selecciones respetan el orden del plan y omiten duplicados.

## Aislamiento y datos

El [laboratorio](../tools/integration/lab.mjs) usa los perfiles `lab` y `seed` de [Compose](../compose.yaml). Reserva un nombre aleatorio `up-audit-check-…`, dos puertos de API libres en `127.0.0.1` y volúmenes propios de dominio, RabbitMQ y auditoría. El origen de los datos es [seed.sql](../backend/dev/database/seed.sql). Consulta las [referencias de prueba](fixtures/README.md).

1. El lanzador descarta las variables de aplicación y de carga heredadas. Verifica motor local, configuración, contenedores, imágenes, red, montajes y todos los puertos efectivos. Coteja la base de cada servicio, las migraciones, el publicador, el consumidor y la delegación antes de usar cuentas o sembrar.
2. Ejecuta dos cargas sobre el mismo proyecto y exige que se conserve el marcador y el conjunto de hechos. Espera al vaciado de Outbox y [compara el contenido](../tools/integration/reconcile.mjs) por UUID entre los dos almacenes. Este tiempo de preparación queda fuera de las latencias.
3. Revalida el laboratorio y la población de referencia en cada escenario. Contrasta los perfiles y el detalle del reporte derivado. Los JWT se proporcionan al proceso de k6 y se excluyen del resumen. No apuntes los escenarios directamente a instalaciones existentes.
4. Al terminar o ante una excepción, el lanzador comprueba otra vez las etiquetas de propiedad antes de retirar sus contenedores, volúmenes, red e imágenes. Una interrupción del proceso por el sistema puede impedir esa limpieza. En ese caso revisa el nombre registrado, los identificadores y las etiquetas de cada recurso. Conserva cualquier recurso de propiedad dudosa.

## Monitorización en directo

```powershell
./scripts/k6.ps1 -Suite acceptance -Observability
./scripts/k6.ps1 -Scenario citizen,audit,map -Observability
```

Elige una orden. El modo habitual sigue funcionando sin infraestructura adicional. `-Observability` se admite en las baterías con laboratorio y las selecciones parciales. Las pruebas `offline` y `binary` no crean visores.

1. El [control de sesión](../tools/integration/monitoring.mjs) añade dos puertos libres en loopback, imágenes fijadas por digest, configuración local de solo lectura y dos volúmenes del proyecto. Contrasta los montajes, la red, los destinos, el estado, la clave de recogida y las imágenes efectivas. No reutiliza las instancias de desarrollo.
2. En la terminal busca las URL **Grafana** y **Prometheus** de la ejecución. Abre Grafana durante el ensayo con la cuenta de demostración de [compose.env](../scripts/env/compose.env). En **UrbanPulse** elige `k6 · Carga del cliente` y filtra por ensayo y operación. Las gráficas de duración muestran el mayor p50, p95 o p99 entre las series elegidas en cada ensayo. Para comparar percentiles de una misma operación, selecciónala y comprueba su número de muestras. Compara los mismos minutos en Servicios, Java, Outbox y Auditoría. El periodo de vaciado inicial puede ocupar varios minutos y forma parte de la preparación. Contexto y su ingesta se prueban en [integración](../docs/observability.md#arranque-reproducible).
3. El receptor Remote Write se habilita solo en el Prometheus de este laboratorio. El lanzador fija `/api/v1/write` en el puerto verificado y activa `experimental-prometheus-rw` con envíos cada segundo. Los identificadores `run` proceden del plan. Cada sesión comienza con un almacén vacío. No añadas URL, UUID, consultas ni tokens como etiquetas. k6 2.4.0 advierte de la retirada de esta salida en la versión 3. Revisa la [compatibilidad](https://grafana.com/docs/k6/latest/results-output/real-time/prometheus-remote-write/) antes de cambiar las versiones admitidas.
4. El [contraste de resultados](observability.mjs) espera muestras nuevas de los dos servidores antes y después del ensayo, sin extender sus iteraciones. Exige el número nominal de peticiones del JSON, los checks, ausencia de fallos inesperados y series de duración de las operaciones. Un smoke puede enviar una única muestra. Usa el acumulado cuando no haya dos puntos para una tasa. Ante discrepancias, revisa el log, los puertos y el resumen antes de interpretar el resultado.
5. Tras comprobar la propiedad se retiran los dos visores y sus volúmenes con el resto del proyecto. No se ofrece una URL persistente. El registro `observation` de cada `*.summary.json` correcto conserva `remoteWriteRequests` y por servidor los instantes de recogida, número de peticiones públicas resueltas, media en ms, 5xx, peticiones internas, heap en bytes y variaciones por fase y resultado. Los contadores del servidor pueden incluir preparación del propio escenario. La comprobación de disponibilidad del laboratorio exige un 401 sin credenciales en `/api/v1/users/me`. Puede aparecer en la vista de rechazos antes de empezar el ensayo o al cambiar de escenario, con ruta `UNKNOWN` si responde el filtro de seguridad. No exijas igualdad entre el total del servidor y las muestras nominales del generador.

[Indicadores exportados](../docs/observability.md#indicadores-de-k6) · [Comparación del cambio](../docs/testing.md#observabilidad-y-rendimiento). La línea base del 20 de diciembre corresponde a otra revisión anterior a la extracción de contexto. Se mantiene como evidencia histórica independiente.

## Qué se exige

El **smoke** comprueba lecturas de titular y operador, pertenencias, catálogos, mis reportes, detalle, historial, revisión y mapa. La prueba de auditoría inicia sesiones sintéticas, exige denegaciones para roles sin permiso y contrasta lista, estadísticas, detalle y autoría. Los escenarios breves de mapa, tramitación y duplicados verifican los marcadores, la respuesta vinculada a su solicitud, la decisión de prioridad y el candidato esperado. La visibilidad exacta de una coordenada y el permiso para abrir el expediente privado se comprueban por separado.

Al final de smoke y aceptación, un único usuario virtual y una sola iteración crean un reporte, leen su ETag, lo corrigen mediante PATCH y comprueban su historial. Solo se puede repetir la lectura de la proyección eventual. El lanzador exige un reporte adicional con versión 1 y tres hechos nuevos conciliados entre ambas bases. Un fallo detiene la secuencia.

La **aceptación** añade tres series cerradas y una abierta antes de la escritura. Cada serie cerrada usa 10 usuarios virtuales, 200 iteraciones por usuario, pausa de 0,5 s y un máximo de 300 s más 15 s de finalización. La mezcla, repetida cada 100 iteraciones, garantiza al menos 100 muestras por operación. Se mide la primera página de 20 elementos.

| Operación nominal | Ciudadanía, por cada una de dos series | Operador, una serie |
| --- | ---: | ---: |
| Mis reportes | 800 | 500 |
| Detalle | 600 | 500 |
| Historial en auditoría | 300 | 300 |
| Categorías | 200 | 200 |
| Departamentos | 100 | 100 |
| Directorio administrativo de reportes en estado `REPORTED` | 0 | 400 |

La serie abierta solicita mis reportes a 4 llegadas/s durante 30 s, con 2 usuarios preasignados y hasta 5. Exige al menos 120 peticiones y cero iteraciones descartadas. Cada iteración nominal hace una petición sin reintentar. El modelo abierto permite detectar retrasos que la pausa del modelo cerrado podría ocultar.

El plazo HTTP es de 10 s. En los perfiles de lectura, k6 exige por operación una tasa de checks `>= 1` y tasas de fallo HTTP y semántico `< 0,01`. En el smoke se exige cero errores. El [resumen de aceptación](measure.mjs) exige además cero errores observados, todos los checks, ausencia de descartes, muestras completas y los recuentos anteriores. Las denegaciones esperadas forman parte del contrato. Un proceso correcto sin suficientes muestras tampoco aprueba la prueba.

## Interpretar la salida

En `k6/results/<sesión>/`, `index.html` y `index.csv` enlazan o resumen cada ejecución. El archivo `*.summary.json` recoge revisión, estado de cambios locales, configuración no secreta, identidades de imagen, muestras, fallos, latencia y caudal. También se guardan consola, muestras JSON y el panel local cuando k6 lo exporta. Los resultados se excluyen de Git.

El caudal divide peticiones nominales por tiempo entre el inicio de la primera iteración y el fin de la última. Los percentiles de `http_req_duration` se calculan por operación mediante interpolación lineal. Con menos de 100 duraciones se publica `null`. Aun con 100, p99 depende de muy pocas observaciones. Una sesión breve con datos precargados y servicios locales ofrece una referencia para comparar ensayos equivalentes. No determina capacidad máxima, SLA ni un objetivo de latencia. Un código 99 de k6 indica umbrales incumplidos. Si falla la preparación, resuelve el diagnóstico antes de analizar rendimiento.

El modo exploratorio realiza carga constante de 60 s, estrés escalonado y pico de hasta 10 usuarios y una permanencia de 900 s con 3 usuarios. Es independiente de la aceptación. La [CI](../.github/workflows/ci.yml) comprueba sintaxis, simulación en VM, cálculo de medidas y código de salida del binario con respuestas sintéticas. Para repetir la parte de Node usa `./scripts/k6.ps1 -Suite offline`.

## Caché del panel municipal

Ejecuta `./scripts/k6.ps1 -Suite dashboard -Observability`. Se mantienen los controles de propiedad, puertos dinámicos y destinos de la batería general. No combines el ensayo con otras cargas. El [lanzador](dashboard.mjs) utiliza dos veces la misma imagen municipal y el mismo PostgreSQL sintético con 10.000 reportes, 9.999 incidencias y la entrega conciliada. Recrea solo el backend, primero con `DASHBOARD_CACHE_ENABLED=false` y después con `true`. Cada arranque parte de una caché vacía y de contadores nuevos en Java. La salida sin `-Observability` conserva las pruebas HTTP y prescinde del contraste con Prometheus.

El [escenario](scenarios/dashboard.js) realiza una comprobación de identidad y 324 lecturas nominales por modo, un usuario virtual operador sin pausa y cuatro selecciones cíclicas sobre `GET /api/v1/analytics/statistics`. Alterna todo el municipio, pendientes, prioridad alta y en curso. El rectángulo y la página no forman parte del agregado.

| Operación k6 | Solicitudes | Interpretación |
| --- | --- | --- |
| `cold` | 4 | Primera petición de cada selección. El arranque del proceso y el login ocurren antes |
| `warmup` | 20 | Cinco ciclos para estabilizar las consultas y la JVM |
| `statistics` | 300 | 75 ciclos. Muestra para p50, p95 y p99 de duración HTTP |

Se exige éxito HTTP, privacidad, coherencia de los cuatro desgloses y estabilidad de la respuesta salvo `calculatedAt`. Se comparan los valores sin depender del orden de las propiedades de los objetos JSON. El orden de los grupos y de los días sí se conserva. Fuera de la ventana se cotejan los agregados entre arranques, el total de la página y, con el técnico del seed, su conjunto reducido y el mapa provincial. En otro conjunto de datos el contorno puede excluir puntos del listado. Se comprueba que la Outbox conserve su tamaño.

En `cache-off.summary.json` y `cache-on.summary.json` busca `operations`, `requestsPerSecond`, `cache` y `observation.server.backend.operations`. El caudal incluye las tres fases. La estimación `cache.size` se toma en Prometheus al finalizar cada ventana y debe quedar acotada por las selecciones del ensayo. En esta secuencia de un usuario, sin concurrencia de lectores para la misma clave, `dashboard_query.success` debe coincidir con las lecturas sin caché o con los fallos de búsqueda en modo activo. Los aciertos evitan el agregado SQL y conservan la revalidación. El [panel técnico](../docs/observability.md#caché-del-panel-municipal) muestra la evolución durante la sesión. La [evidencia local](../docs/testing.md#panel-municipal-y-caché-del-31122026) se distingue de la referencia histórica siguiente.

## Línea base local

Sesión de 2026-12-20 (UTC), k6 2.4.0 en Windows y Docker Desktop con el motor Linux, 16 CPU lógicas y 3.961.147.392 bytes de memoria asignados al motor. Revisión `c57c391` con los cambios locales de backend, 10.000 reportes, 9.999 incidencias y 11.572 hechos conciliados antes de medir. Los contenedores compartían máquina con el generador de carga.

| Operación | Ciudadanía 1 | Ciudadanía 2 | Operador |
| --- | ---: | ---: | ---: |
| Mis reportes | 17,536 / 25,137 | 14,661 / 18,885 | 11,373 / 16,714 |
| Detalle | 17,634 / 22,243 | 14,163 / 18,226 | 11,236 / 16,456 |
| Historial | 39,038 / 45,367 | 28,465 / 31,894 | 27,931 / 31,923 |
| Categorías | 12,951 / 18,558 | 10,410 / 14,865 | 8,752 / 14,101 |
| Departamentos | 12,940 / 19,641 | 11,261 / 13,340 | 9,028 / 11,198 |
| Bandeja de reportes | — | — | 28,483 / 34,724 |

Cada celda indica **p95 / p99 en ms**. El caudal de las series cerradas, en el mismo orden, fue de 19,438 / 19,516 / 19,519 peticiones/s. La serie abierta registró 120 peticiones, 4,032 peticiones/s y 12,118 / 13,259 ms. Las cuatro series sumaron 6.120 solicitudes, sin errores HTTP, fallos semánticos ni iteraciones descartadas. El historial incluye la autorización remota y la lectura de la base de auditoría. La duración de cada petición reúne el envío, la espera y la recepción. Estas muestras no permiten atribuir el tiempo a un componente concreto.
