# Estrategia de pruebas

Las [instrucciones de ejecución](../scripts/README.md) y los [requisitos del entorno](../backend/README.md) se comparten con la CI. Los ensayos locales usan cuentas sintéticas y recursos desechables.

| Alcance | Ejecución | Evidencia esperada |
| --- | --- | --- |
| Unitarias, MVC y API | `test.ps1 -Target all -Unit` | Reglas de negocio, permisos, validación y errores. Surefire en Java y pytest sin PostGIS en contexto |
| Persistencia e integración | `test.ps1 -Target all -Integration` | PostgreSQL, PostGIS y RabbitMQ en Testcontainers para Java con Failsafe. PostGIS desechable y pytest en contexto |
| Contratos | `openapi.ps1 -Validate` y `events.ps1 -Check` | Tres API públicas, contrato interno, ejemplos, dos versiones AMQP y sincronización de clases |
| Utilidades | `test.ps1 -Target tools` | Selección de laboratorio, conciliación y cuarentena |
| Cliente | `npm test` desde `frontend/` | Cliente HTTP, permisos y formularios con datos simulados |
| Rendimiento | [Baterías k6](../k6/README.md) | Checks, muestras y latencias por operación en un proyecto aislado |

Las [pruebas del cliente](#cliente-expo) distinguen los dobles aislados de los recorridos que escriben en el laboratorio integrado.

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

`npm test` comprueba la copia local de Leaflet, el contorno provincial y los avisos de licencia, y ejecuta las pruebas de Node de los servicios, permisos, formularios y recorridos con datos simulados. Para comprobar los paquetes nativos, ejecuta desde `frontend/` el mismo comando de exportación con `--platform android --output-dir "$env:TEMP/urbanpulse-android-test"` y `--platform ios --output-dir "$env:TEMP/urbanpulse-ios-test"`. Usa directorios distintos de la exportación destinada a Nginx. La exportación comprueba Metro y el código de cada plataforma. Las pruebas de permisos, almacenamiento, navegación, ficheros, ubicación y WebView en equipos reales requieren una compilación nativa.

### Laboratorio en navegador

Comprueba en Docker Desktop el proyecto, los puertos libres y los volúmenes según la [guía de ejecución](../scripts/README.md). Utiliza un laboratorio local de uso exclusivo con datos desechables. El modo `integration` conserva los datos entre arranques. En la raíz, ejecuta `./scripts/run.ps1 -Mode integration -Seed -Web -Build`. Espera al final del seed, a la primera publicación de `demo` y al envío de la Outbox inicial. Comprueba las sondas de las tres API y abre [Expo](http://localhost:8888). Se necesita Chrome instalado para Playwright o un ejecutable compatible indicado en `CHROME_EXECUTABLE`.

| Desde `frontend/` | Alcance |
| --- | --- |
| `npm run test:integration` | Usa el cliente HTTP contra los tres servidores y Mailpit. Comprueba CORS, identidad, permisos, las nueve operaciones de contexto, ausencia del catálogo en el dominio, invitaciones, ETag, eventos y estadísticas. |
| `npm run test:browser` | Abre la aplicación en Chrome. Recorre las cuentas, la revisión, el trabajo individual y colectivo, los conflictos, la privacidad, el mapa, los activos y la auditoría. Comprueba peticiones, teclado, tamaños y accesibilidad con axe. La ubicación del navegador se controla en la prueba. |
| `npm run test:isolated` | Intercepta las tres API en el navegador y bloquea los demás destinos externos. Prueba respuestas de error, pérdida de acceso, conflictos, caducidad, fotografías y límites del mapa con dobles. Comprueba los borradores al usar Atrás y Adelante y al recuperar la conexión. Solo necesita la web local con los orígenes sintéticos. |

Las dos primeras baterías **escriben datos**. [El control de entorno](../frontend/scripts/test-lab.cjs) verifica el proyecto integrado, los servicios y el seed antes de comenzar. El límite de accesos por IP o cuenta se comparte entre baterías y recorridos a mano. Si llega un 429, respeta `Retry-After` antes de repetir la prueba. El almacén de objetos permanece deshabilitado. Las pruebas de fotografías con dobles y el tratamiento del fallo real del almacén no acreditan una subida a un proveedor. Para repetir los recorridos a mano, consulta [Desarrollo](development.md#recorridos-del-cliente). Al terminar, detén el laboratorio con `./scripts/run.ps1 -Mode integration -Seed -Web -Action stop` desde la raíz.

## Verificación automática

- `./scripts/test.ps1 -Target independent` comprueba permisos, ingesta y recuperación con el doble HTTP. Usa puertos de loopback libres y un identificador nuevo por envío.
- `./scripts/test.ps1 -Target e2e` comprueba las dos imágenes optimizadas, JWT, permisos, Outbox, entrega, reintentos y disponibilidad. Añade `-Seed` para cargar dos veces la población sintética y contrastar el marcador de idempotencia.

El [lanzador](../tools/integration/lab.mjs) usa el perfil `lab` de [Compose](../compose.yaml). Comprueba contexto Docker, variables resueltas y ausencia de recursos previos. Construye los dos artefactos, valida sus etiquetas de catálogo, inicia un proyecto de uso único y confirma imágenes, red, volúmenes, puertos y conexiones SQL efectivas. Expone solo dos puertos aleatorios en loopback. El lector escucha en 8181 dentro del laboratorio para comprobar que la sonda respeta `PORT`. El SMTP termina en Mailpit y el endpoint S3 queda inactivo.

El [E2E](../tools/integration/integration-e2e.mjs) carga identidades mínimas en una base vacía. Con `-Seed` sustituye esa preparación por dos ejecuciones del seed completo y comprueba su idempotencia. Interrumpe el broker, reinicia el dominio, detiene el consumidor y prueba ingesta sin autorización disponible. Simula una reentrega cambiando el estado de publicación de hechos sintéticos ya confirmados. Comprueba la respuesta de las sondas ante la pérdida y recuperación del PostgreSQL municipal. Estas operaciones mutativas se limitan al proyecto efímero.

La [conciliación](../tools/integration/reconcile.mjs) compara la cantidad y el SHA-256 de los cuerpos ordenados por UUID. Normaliza instantes y nulos opcionales y excluye metadatos de transporte y recepción. El ensayo contrasta también cada pareja de hechos de alta, reentrega sin segunda inserción, permisos, CORS, contexto y correlación HTTP. Al salir, el lanzador comprueba la pertenencia de recursos antes de retirarlos. Una interrupción externa puede dejar recursos que requieren identificación y revisión antes de su retirada.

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
