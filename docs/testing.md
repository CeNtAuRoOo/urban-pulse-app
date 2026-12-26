# Estrategia de pruebas

Las [instrucciones de ejecución](../scripts/README.md) y los [requisitos del entorno](../backend/README.md) se comparten con la CI. Los ensayos locales usan cuentas sintéticas y recursos desechables.

| Alcance | Ejecución | Evidencia esperada |
| --- | --- | --- |
| Unitarias y MVC | `test.ps1 -Target all -Unit` | Reglas de negocio, permisos, validación y errores. Informes de Surefire |
| Persistencia e integración | `test.ps1 -Target all -Integration` | PostgreSQL, PostGIS, RabbitMQ y transacciones en Testcontainers. Informes de Failsafe |
| Contratos | `openapi.ps1 -Validate` y `events.ps1 -Check` | Tres API, ejemplos, dos versiones AMQP y sincronización de clases |
| Utilidades | `test.ps1 -Target tools` | Selección de laboratorio, conciliación y cuarentena |
| Cliente | `npm test` desde `frontend/` | Cliente HTTP, permisos y formularios con datos simulados |
| Rendimiento | [Baterías k6](../k6/README.md) | Checks, muestras y latencias por operación en un proyecto aislado |

Las pruebas de Node del cliente usan [frontend.test.env](../scripts/env/frontend.test.env). La prueba HTTP manual de Expo opera sobre datos de demostración y modifica el entorno. Sus flujos antiguos de incidencias siguen sujetos a la [adaptación del cliente](pending.md#adaptaciones-aprobadas).

En local puedes añadir `-Docker` a cualquiera de los dos comandos de pruebas Java para ejecutar Maven y el JDK en Docker. Los informes quedan en `target/surefire-reports` y `target/failsafe-reports` del módulo correspondiente. Para reproducir la secuencia completa sigue la [guía del backend](../backend/README.md).

Cada módulo Java guarda los valores de prueba en `src/test/resources/application-test.properties`. Las direcciones y puertos de los contenedores los aporta `@DynamicPropertySource`. Los perfiles de [proveedores externos](../backend/README.md#pruebas-externas-excluidas) quedan fuera de la CI ordinaria.

## Verificación automática

- `./scripts/test.ps1 -Target independent` comprueba permisos, ingesta y recuperación con el doble HTTP. Usa puertos de loopback libres y un identificador nuevo por envío.
- `./scripts/test.ps1 -Target e2e` comprueba las dos imágenes optimizadas, JWT, permisos, Outbox, entrega, reintentos y disponibilidad. Añade `-Seed` para cargar dos veces la población sintética y contrastar el marcador de idempotencia.

El [lanzador](../tools/integration/lab.mjs) usa el perfil `lab` de [Compose](../compose.yaml). Comprueba contexto Docker, variables resueltas y ausencia de recursos previos. Construye los dos artefactos, valida sus etiquetas de catálogo, inicia un proyecto de uso único y confirma imágenes, red, volúmenes, puertos y conexiones SQL efectivas. Expone solo dos puertos aleatorios en loopback. El lector escucha en 8181 dentro del laboratorio para comprobar que la sonda respeta `PORT`. El SMTP termina en Mailpit y el endpoint S3 queda inactivo.

El [E2E](../tools/integration/integration-e2e.mjs) carga identidades mínimas en una base vacía. Con `-Seed` sustituye esa preparación por dos ejecuciones del seed completo y comprueba su idempotencia. Interrumpe el broker, reinicia el dominio, detiene el consumidor y prueba ingesta sin autorización disponible. Simula una reentrega cambiando el estado de publicación de hechos sintéticos ya confirmados. Comprueba la respuesta de las sondas ante la pérdida y recuperación del PostgreSQL municipal. Estas operaciones mutativas se limitan al proyecto efímero.

La [conciliación](../tools/integration/reconcile.mjs) compara la cantidad y el SHA-256 de los cuerpos ordenados por UUID. Normaliza instantes y nulos opcionales y excluye metadatos de transporte y recepción. El ensayo contrasta también cada pareja de hechos de alta, reentrega sin segunda inserción, permisos, CORS, contexto y correlación HTTP. Al salir, el lanzador comprueba la pertenencia de recursos antes de retirarlos. Una interrupción externa puede dejar recursos que requieren identificación y revisión antes de su retirada.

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

`mvn -B clean test` en `urban-context/` ejecuta unitarios, `@WebMvcTest` y `UrbanContextServiceImplTest` (mock). `mvn -B verify` ejecuta `UrbanContextIntegrationTest` con Testcontainers PostGIS efímero. `spring.grpc.server.port=0` evita colisión con el contenedor local. El secreto JWT de test está en `src/test/resources/application-test.properties` y no se reutiliza en producción. [ADR-020](adr/ADR-020-contexto-urbano-microservicio.md).