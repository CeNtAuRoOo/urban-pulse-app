# Changelog

Registro de cambios relevantes de UrbanPulse, inspirado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/). La documentación diferencia el diseño, la implementación versionada, las pruebas ejecutadas y el despliegue real; **ningún cambio descrito aquí implica por sí mismo despliegue en Neon/producción**.

## Sin publicar

### Panel municipal, caché y herramientas de entrega

- [DD-007](docs/design-docs/DD-007-dashboard-municipal.md) reúne indicadores, distribución, altas, mapa y listado en el inicio del personal operativo. La API 0.11.0 añade estadísticas y expedientes del panel y el ámbito opcional del mapa. El visor ciudadano conserva su política.
- [ADR-022](docs/adr/ADR-022-analitica-operativa.md) incorpora caché global de estadísticas con reautorización, caducidad e invalidación tras commit. Se añaden contadores, visualización en Grafana y [comparación k6](k6/README.md#caché-del-panel-municipal).
- [Swagger UI](tools/openapi/README.md) permite probar las tres API públicas en loopback. Los cuatro contratos declaran MIT sobre los artefactos propios y conservan los derechos de terceros. Se actualiza Redocly, se declaran los validadores de pruebas y se genera ReDoc con los recursos de visualización integrados.
- Se documentan [los doce factores](docs/architecture.md#evaluación-twelve-factor), el cierre ordenado de Java y la aceptación del equipo de los diseños pendientes. La asociación contextual al expediente y el despliegue en AWS siguen pendientes.

### Observabilidad y licencia

- [ADR-021](docs/adr/ADR-021-observabilidad-local.md) incorpora registros JSON en INFO y DEBUG, correlación y métricas de los dos servicios Java, la API de contexto y el programador. La [referencia de indicadores](docs/observability.md) explica los límites de cada señal.
- `run.ps1 -Observability` activa Prometheus y Grafana locales con recogida protegida y vistas provisionadas. `k6.ps1 -Observability` crea sus propios visores durante el ensayo y conserva el resumen junto a los [informes](k6/README.md). [Comparación de rendimiento](docs/testing.md#observabilidad-y-rendimiento).
- Se añade la [licencia MIT](LICENSE) al código propio y a sus paquetes. La titularidad debe confirmarse antes de integrar el cambio.

### Contexto urbano

- [ADR-020](docs/adr/ADR-020-contexto-urbano-microservicio.md) traslada la lectura de activos del dominio a un servicio Python REST en 8083. Expo conserva catálogo, ficha y proximidad mediante `EXPO_PUBLIC_CONTEXT_API_URL`. Las continuaciones antiguas dejan de ser válidas.
- El dominio autoriza cada petición. La ingesta municipal, las áreas y las observaciones AEMET por estación utilizan un PostGIS propio con Alembic. La V1 municipal deja de crear el esquema `cartografia`, su tabla y sus índices. Conserva PostGIS para la búsqueda de duplicados. [Transición](urban-context-service/README.md#transición-del-catálogo).
- La construcción del [paquete Python](urban-context-service/README.md#pruebas-y-diagnóstico) excluye los archivos `.env*` también fuera de Git y verifica los módulos de la distribución antes de ejecutar las pruebas.

### Desarrollo y documentación

- La V1 municipal reúne el esquema completo para bases vacías. Auditoría conserva sus cuatro migraciones.
- Los dos servicios Java usan Actuator y separan la configuración de desarrollo de la de pruebas. Los metadatos de Spring describen las propiedades personalizadas.
- Los [scripts de PowerShell](scripts/README.md) reúnen ejecución, pruebas y generación de documentación. Compose selecciona los servicios por perfil y renueva en desarrollo los volúmenes de dominio, auditoría y RabbitMQ. El de contexto se conserva. Las pruebas Java se pueden ejecutar en Docker.
- Las [fuentes OpenAPI](docs/api/README.md) se agrupan en `backend`, `audit-service`, `urban-context-service` e `internal`. La validación genera el YAML público. El generador produce también el HTML y conserva los argumentos de npm en Windows.
- Los [contratos de eventos](docs/events/README.md), la [operación](docs/operations.md) y las [pruebas](docs/testing.md) se documentan junto al resto del sistema. Los [diagramas](docs/diagrams/README.md) tienen una fuente Mermaid por vista. Los SVG y los dos derivados de OpenAPI quedan fuera de Git.

### Cliente universal

- El lockfile actualiza `node-forge` de 1.4.5 a 1.6.0 para corregir los avisos de seguridad de esta dependencia de las herramientas de Expo. Se conserva el SDK 58.
- Se renueva la navegación por permisos en Expo Router y la presentación en móvil, tableta y escritorio. La sesión recupera las pertenencias vigentes y separa los datos de cada cuenta. El cliente incorpora el registro, la verificación, el perfil, las invitaciones y la administración de personal, catálogos y equipos.
- El alta, la edición condicional, las evidencias y la revisión operan sobre reportes. Las bandejas de incidencias permiten gestionar duplicados, prioridad, derivación, transferencias, asignaciones, comentarios, resolución y supervisión con las versiones del servidor.
- El mapa provincial respeta el ámbito y la precisión publicados. Se añade la consulta de activos urbanos y de proximidad. El historial individual y el registro general usan la API pública de auditoría. El panel admite estadísticas de hasta 31 fechas UTC inclusivas.
- El [cliente](docs/architecture.md#cliente-universal) utiliza Expo SDK 58. Las [pruebas](docs/testing.md#cliente-expo) cubren HTTP, navegación con las tres API y regresiones con dobles aislados. Compose conserva las dependencias en la imagen. La SPA se distribuye con Nginx y los tres orígenes públicos de compilación.

### Dominio, API y auditoría

- El backend escribe hechos de negocio en la Outbox municipal. Auditoría consume mensajes v1 y v2 desde RabbitMQ, verifica duplicados y conserva el registro en su propia base. El historial por reporte se consulta allí con autorización delegada y consistencia eventual. ADMIN y AUDITOR acceden al registro general. [Integración](docs/operations.md).
- Las cuentas, los catálogos y las bandejas aplican límites y órdenes estables. El historial de pertenencias y las colecciones cronológicas usan cursores vinculados al ámbito de lectura. Las estadísticas de auditoría exigen un intervalo de hasta 31 fechas UTC inclusivas.
- Se han reforzado las validaciones HTTP, la revalidación de permisos bajo bloqueo y las garantías de fechas, fotografías y compensación. Un commit de resultado desconocido conserva el objeto para conciliación.
- [Despliegue](docs/deployment.md) describe la instalación de las tres bases y el orden de activación.
- La CI comprueba ambos artefactos Java y sus contratos y reproduce fallos y recuperación en proyectos aislados. El trabajo `context` verifica en Docker el paquete Python, las migraciones, la ingesta sintética, el contrato y las consultas sobre PostGIS. [k6](k6/README.md) dispone de regresiones sin red, smoke y una línea base local con ambos servicios.
- Los avisos ciudadanos se registran y revisan en `/reports`. Cada alta abre una incidencia operativa con identidad, ubicación y versión propias. La prioridad y la clasificación común corresponden al expediente.
- Las evidencias y el historial individual utilizan el ID del reporte. El mapa publica un único punto por expediente con la precisión autorizada. La confirmación de un duplicado traslada el reporte y conserva el origen si tiene historial operativo.
- Las incidencias admiten derivación y transferencia antes de distribuir trabajo. La coordinación vigente permite consultar reportes validados y modificar la prioridad en el departamento responsable.
- La API 0.10.0 mantiene `/api/v1`. [API](docs/api/README.md) · [Modelo](docs/domain-model.md).
- Las asignaciones y las bajas respetan las fechas de las pertenencias que habilitan el trabajo. Si el reloj retrocede, la prioridad y la derivación siguen quedando después de los comentarios ya publicados.
- La migración inicial V1 incluye equipos y adscripciones históricas, asignaciones, comentarios y evidencias de trabajo. El mapa y el seguimiento aplican el ámbito técnico vigente. La revisión de un reporte sigue su propio ciclo.
- La aceptación colectiva permite que otro miembro vigente complete el trabajo. La supervisión puede retirarlo, reabrir una incidencia resuelta o cerrarla tras revisar los reportes tardíos.

## 2026-11-17 — Catálogo consultable de Contexto Urbano

> Las entradas fechadas conservan el estado de cada entrega. Para ejecutar la versión actual, consultar [desarrollo](docs/development.md), [API](docs/api/README.md) y [pruebas](backend/README.md).

- V1 instala PostGIS y el catálogo vacío en `cartografia`. Compose y Testcontainers utilizan la misma imagen PostgreSQL 18/PostGIS 3.6.
- `GET /api/v1/urban-assets` limita ambos modos de consulta a 500 filas. La respuesta conserva el ID numérico y WKT métrico y oculta los contactos de origen. La adquisición de datos municipales queda fuera de esta fase.
- Integración HTTP con Flyway, Hibernate Spatial y JWT, regresiones del inventario OpenAPI y conservación de las pruebas offline de k6. [Decisión del catálogo](docs/adr/ADR-018-catalogo-espacial.md).

### Desarrollo reproducible y documentación de aquella iteración

- La carga inicial de Compose incorporó 10.000 avisos sintéticos en PostgreSQL desechable. Tras la separación de reporte y expediente, esos datos representan 10.000 reportes asociados a 9.999 incidencias operativas. [Desarrollo](docs/development.md).
- La geografía provincial permanece fija al final de V1. El cambio de checksum requiere recrear las bases locales anteriores. [Procedencia y diseño](docs/design-docs/DD-004-territorio.md).
- El lanzador local agrupa las pruebas offline, login, lecturas y escritura final. CI comprueba sintaxis y regresiones offline junto a las suites Java y Redocly. [Batería](k6/README.md).
- La documentación reúne decisiones, diseños de subsistemas y un [registro de pendientes](docs/pending.md).

### Pruebas Grafana k6 (17/11/2026)

- Batería modular de scripts k6 y documentación: smoke por rol, lectura con perfiles load/stress/spike/soak, tasa fija, Mapas, consultas de Tramitación/Duplicados y alta/corrección controlada de una incidencia.
- Configuración por entorno, fixtures explícitos, JWT provisionados, guardas de aislamiento/carga/escritura, checks y umbrales iniciales configurables; resultados y manifiestos privados ignorados.
- Validación estricta de proyecciones públicas y objetos anidados, ETag SHA-256, configuración vacía y RUN_ID documentado de forma uniforme. Regresiones offline reproducibles con ejemplos versionados y dobles sin red; smoke exige cero fallos funcionales y conserva latencias sin threshold p95, mientras load/arrival mantienen sus criterios.
- Guía PowerShell, dashboard/HTML opcionales y comprobación sintáctica sin tráfico. Scripts implementados y aún no ejecutados con k6 real; no hay mediciones k6 ni cambios de negocio, contrato, CI o infraestructura.

### Integración de Duplicados y Mapas (16–17/11/2026)

- Merge real de main `b08ad608` sobre Mapas `50d7ed7`, con base histórica `27357ea1`; reconciliación de código, pruebas, contrato y documentación.
- Backend Mapas provincial IGN, publicación por VALIDATE histórico, permisos vigentes, punto público estable de celda de 100 m, filtros y clustering; límite 1000, 422, timeout 5 s/503 y cuota 429. Conserva rendimiento/equivalencia y ADR-017; sin visor ni capas urbanas.
- Duplicados: ranking de las veinte mejores sugerencias entre todos los candidatos válidos de ±72 h y 250 m, con timeout SQL 5 s/503 explícito, sin truncado previo a 100. Decisión aprobada en esta integración. Confirmación humana simétrica, auditoría y originales intactos; semántica textual pendiente.
- Motivo opcional de hasta 2000 puntos Unicode tras trim, par UUID compatible con PostgreSQL y limpieza de cuentas consciente de las nuevas FK.
- Única V1 ejecutable con 16 tablas y geografía generada intacta. Las antiguas V2/V3/V5 quedan como antecedentes en Git, sin ruta de actualización de bases con datos.
- Conservadas las regresiones de privacidad y N+1 de A/C; ampliadas pruebas HTTP, ranking, concurrencia, rollback e instalación. Resultados de esta ejecución en [Diseño territorial](docs/design-docs/DD-004-territorio.md).
- Contrato 0.8.0 conjunto: 77 operaciones, 47 implementadas y 30 futuras; YAML/HTML derivados de fuentes modulares. CI refuerza paridad, generación y ejemplos HTTP.
- Fuentes .drawio actualizadas; los ocho SVG permanecen idénticos y pendientes de exportación manual. No implica despliegue ni acceso a Neon.

Las entradas siguientes son **históricas**: sus cifras y secuencias de migración describen la fecha indicada, no el esquema vigente.

### Tramitación, primera fase — contrato 0.8.0 (15/11/2026)

- Revisión correctiva: historial sin identidad de autores distintos del informante, también en PATCH municipal; auditoría real conservada. uploadedBy de Evidencias pasa a null para otros autores, con autorización expresa.
- Contrato latestReview nullable corregido y limitación de snapshot fotográfico documentada; sin alterar Incident.version por fotos.

- Diez operaciones de revisión, solicitudes/respuestas y prioridad MANUAL; clasificación activa obligatoria al validar y prohibición de autorrevisión.
- AWAITING_INFORMATION, snapshot histórico y respuestas únicas en V2 aditiva; traslado de persistencia histórica a processing.
- Versión esperada, bloqueos coordinados, auditoría atómica, proyección institucional y consulta SQL por prioridad.
- Evidencias congeladas después de validar/rechazar, con compensación de subidas concurrentes; lecturas conservadas.
- OpenAPI 0.8.0 y documentación actualizada. Sin frontend, correo ni fases posteriores. SVG regenerados manualmente por el usuario después de la implementación, incluida ER05; conservados por la revisión correctiva.

### Detección de incidencias duplicadas — RF16 (14/11/2026, entrega histórica de B)

- Implementado el mecanismo de detección de posibles incidencias duplicadas. El sistema analiza incidencias candidatas teniendo en cuenta la proximidad geográfica, la diferencia temporal y la categoría.

- Incorporado un algoritmo heurístico de puntuación de similitud entre 0 y 1, con ponderaciones del 60 % para ubicación, 30 % para tiempo y 10 % para coincidencia de categoría. Cuando no se dispone de categoría en ambas incidencias, se ajusta la ponderación entre ubicación y tiempo.

- Cálculo de distancia geográfica mediante la fórmula Haversine y aplicación de límites de proximidad de 250 metros y ventana temporal de 72 horas.

- Búsqueda de hasta 100 incidencias candidatas, exclusión de la propia incidencia y de relaciones ya existentes, ordenación por puntuación y devolución de un máximo de 20 sugerencias.

- Cada sugerencia incluye el identificador de la incidencia candidata, la puntuación obtenida y los motivos de coincidencia, como proximidad geográfica, cercanía temporal o categoría compartida.

- Incorporada la confirmación manual de relaciones de duplicidad por personal autorizado (OPERATOR o ADMIN). La detección genera sugerencias, pero no confirma duplicados automáticamente.

- Persistencia de las relaciones confirmadas, incluyendo las incidencias relacionadas, el usuario que realiza la confirmación, la fecha y el motivo cuando se proporciona. Se conservan los reportes originales y se impiden las relaciones de una incidencia consigo misma y las duplicadas.

- Expuestas las operaciones REST para consultar candidatos y confirmar relaciones bajo /api/v1/incidents/{incidentId}/duplicate-candidates y /api/v1/incidents/{incidentId}/duplicate-links.

- Verificación satisfactoria de la implementación mediante la ejecución completa de la suite de pruebas, incluyendo las pruebas de integración con PostgreSQL. Todos los tests finalizaron correctamente.

- Implementación y validación en el entorno local; esta entrega no acredita despliegue en Neon ni en producción.

### CI y PostgreSQL local (14/11/2026)

- GitHub Actions para PR hacia main, push a main y ejecución manual: Maven/Surefire/Failsafe con nueve suites PostgreSQL aisladas, npm test/TypeScript/ESLint/Expo, OpenAPI y Compose. Sin secretos remotos ni CD.
- PostgreSQL 18 Alpine persistente y saludable en el único Compose de desarrollo; backend 8080, frontend 8888 y Mailpit web 9999 en loopback. Neon PostgreSQL reservado a producción; Neon Object Storage se mantiene en ambos entornos.
- Guía de desarrollo, seguridad, arquitectura y ADR alineados con Docker, archivos privados existentes, persistencia al cambiar de rama y coordinación de versiones Flyway. V1 conservada sin modificaciones. CI valida solo el Compose vigente; URL local OpenAPI y artefactos actualizados a 8080.
- Reloj estable en DepartmentPostgresIT e IncidentPostgresIT para que las comprobaciones de permisos con JWT no dependan de ajustes de hora del host/VM.
- Script npm test para las pruebas node:test existentes; documentación del frontend alineada con el panel conectado.

### Evidencias privadas y esquema inicial consolidado (11/11/2026)

- Cinco operaciones anidadas bajo incidencias con JWT real, visibilidad compartida, JPEG/PNG, 10 MiB, máximo cinco activas resistente a concurrencia y DELETE lógico auditado.
- Recodificación sin EXIF/GPS, nombres seguros, límites de memoria y compensación S3 ante fallos SQL; objetos de bajas retenidos para futura política de purgado.
- Una única V1 con 14 tablas y restricciones finales, por decisión previa a la primera aplicación de Flyway sobre destinos vacíos. Las menciones de V2–V5 en entradas anteriores son históricas y no describen migraciones ejecutables actuales.
- OpenAPI 0.7.0 mantiene /api/v1: 34 operaciones implementadas y 37 futuras. Documentación y fuentes drawio alineadas; SVG históricos preservados.
- Verificación aislada: 285 pruebas correctas (171 unitarias/MVC y 114 IT PostgreSQL), sin fallos ni omisiones. Neon real no ejecutado.

## Revisión histórica del 04–05/11/2026

- Revisión correctiva de Incidencias: fixture propio de paginación restaurado y aislado; ETag fuerte opaca del detalle completo (cambio aprobado del formato decimal), precisión temporal estable y precondiciones sobre datos relacionados.
- Límite bruto de 64 KiB en POST/PATCH de Incidencias, con 413; reutilización del cuerpo almacenado sin cambiar las cuotas de Autenticación/Invitaciones.
- V3 aditiva para invariantes de revisión/prioridad, límites Java de StatusChange y regresiones SQL/HTTP; sin reescribir V1/V2 ni habilitar Tramitación.
- Trazabilidad RF01–RF26, estado explícito de operaciones OpenAPI y corrección de contradicciones documentales. Resultados comprobados en la guía de desarrollo.

### Incidencias (05/11/2026)

- Seis operaciones backend de registro, listados, detalle, corrección e historial. Informante JWT, REPORTED inicial, permisos por titularidad/rol global y corrección solo en REPORTED.
- V2 con Incident, Location/Coordinates embebidos y estructuras StatusChange/IncidentReview/PriorityDecision sin operaciones. Auditoría atómica CREATED/UPDATED, @Version y ETag/If-Match con 428/412; no-op sin evento.
- OpenAPI 0.6.0, roadmap del modelo objetivo, ADR de ciclo/concurrencia y fuentes de diagramas distinguen datos actuales y funciones futuras.
- Limpieza de cuentas conserva las nuevas referencias históricas; los tests existentes reconocen V1/V2/V3. No se aplican migraciones a Neon.

### Añadido

- Cinco operaciones de Usuarios en `identity`: perfil propio, consulta administrativa, listado paginado y activación/desactivación. Roles globales y pertenencias activas/históricas en registro, login y consultas; DTO estrictos y sin credenciales.
- Ciclo interno de altas y bajas departamentales en `organization`, con historial, reingresos y cuenta activa/verificada. Una sola entidad, repositorio e índice parcial compartidos con Invitaciones; sin nuevas rutas de pertenencias.
- Protección transaccional del último ADMIN activo y verificado; autodesactivación permitida cuando queda otro. ADR-012, ADR-013 y contrato OpenAPI 0.5.0 actualizados.

### Corregido

- Nombre público normalizado antes de validar, contado en puntos Unicode y alineado con PostgreSQL; evita errores SQL tras recortar el nombre.
- Limpieza de cuentas caducadas compatible con todas las FK históricas, sin borrado de evidencia ni bloqueo del resto del lote.
- Roles de usuarios recuperados en lote sin N+1; bloqueos de perfil, actividad y pertenencias evitan actualizaciones perdidas y bajas simultáneas incoherentes.
- Esquema de Usuarios y pertenencias mantenido en la V1 única para destino vacío, sin duplicar migraciones ni precargar catálogos.
- Longitudes Unicode de nombre y descripción de Departamentos alineadas con PostgreSQL y OpenAPI, tanto en alta como en PATCH; los caracteres suplementarios cuentan como un punto de código.

### Verificado el 04/11/2026

- `clean verify -Ppostgres-it`: **228 pruebas correctas** (148 Surefire y 80 Failsafe en siete suites PostgreSQL), sin fallos, errores ni omisiones. V1 única y Hibernate validados en PostgreSQL 18.6 efímero con Java 25.0.4.
- Frontend: ESLint y TypeScript correctos. Redocly 2.16.0: contrato 0.5.0 válido, YAML/HTML regenerados, dos avisos conocidos. Tres fuentes draw.io y siete SVG validados como XML e inspeccionados visualmente.

### Pendientes actuales

Aplicación controlada de la única `V1__initial_schema.sql` consolidada durante la preparación del despliegue productivo en Neon (todavía no acreditado), primer administrador, API de retirada de permisos, equipos, tramitación, retención/purgado de fotografías, UI de evidencias, auditoría administrativa completa RF18, SMTP fiable, políticas de retención, claves rotables, CD, imágenes de producción y pruebas móviles/end-to-end. Autenticación, Usuarios, Invitaciones, Departamentos, Categorías, Incidencias y Evidencias ya están implementados; sus pruebas aisladas no acreditan despliegue.

## 2026-11-03 — Categorías en el backend modular

- Cuatro operaciones de Categorías en `categories`, con correo verificado y ADMIN global para escritura. Nombre Unicode único incluso inactivo, PATCH estricto y desactivación/reactivación sin borrado.
- Definición de Categorías incorporada a la única V1 para bases vacías, sin semillas, código ni fechas internas. Se conservan las restricciones y bloqueos de los demás módulos.
- Pruebas MVC, de servicio y PostgreSQL: unicidad concurrente, renombrados, bloqueo de actualizaciones parciales y permisos vigentes. [Resultados](docs/development.md#verificación-del-backend).
- Contratos y documentación de catálogos mantenidos en API, dominio, arquitectura y ADR; OpenAPI 0.5.0, bundle/HTML y fuentes drawio actualizados. RF18 e Incidencias continúan pendientes.

## 2026-11-02 — Integración de Departamentos e Invitaciones

- Administración de departamentos incorporada en `organization`, con entidad/repositorio compartidos y bloqueos compatibles con canjes y pertenencias.
- Contrato completo de Department aprobado; única `V1__initial_schema.sql` para bases vacías, sin departamentos precargados.
- Se conservan las suites de ambas ramas y se cubre la interacción entre PATCH, canje e historial.
- Documentación modular y fuentes `.drawio` integradas. En esta entrega se conservaron los SVG originales; posteriormente se regeneraron manualmente desde diagrams.net, como recoge el [estado actual de los diagramas](docs/diagrams/README.md#criterios-de-sincronización). Resultados de ejecución en [Desarrollo](docs/development.md).

## 2026-10-31 — Entrega modular de Invitaciones

### 2026-10-31 — Reorganización del backend por funcionalidades

**Cambio anterior a la implementación de Invitaciones en el historial de commits**: `c393418` (`refactor(backend): reorganizar la estructura de directoros por funcionalidad en vez de por capas`). Se conserva un **único monolito Spring Boot**, ahora estructurado en los módulos `auth`, `identity`, `invitations`, `organization`, `audit` y `shared`, sustituyendo los paquetes globales `config`, `controller`, `dto`, `entity`, `repository`, `service`, `security` y `exception`. Las capas técnicas viven dentro de cada módulo cuando son necesarias.

- `auth`: controlador, DTO, servicios JWT y verificación, SMTP de verificación, filtros de cuotas y limpieza.
- `identity`: `User`, `Role`, `RoleCode`, `UserRole`, preferencias y repositorios comunes.
- `organization`: base de departamentos y pertenencias, sin CRUD de Catálogos ni equipos.
- `audit`: eventos y persistencia reutilizables.
- `shared`: configuración central de Spring Security, JWT/autoridades, `ProblemDetail`, correo SMTP común, limitadores de tasa, `PageMetadata` y S3.
- `invitations`: módulo que se incorpora **después** en la secuencia de commits; controlador, DTO, servicio transaccional, HMAC, persistencia, correo y filtro de canje.
- Pruebas Java reubicadas en los mismos módulos; `NeonConnectivityIT` pasa a `shared/storage/integration/`. No es una división en microservicios ni un cambio de rutas HTTP por sí mismo.

### 2026-10-31 — Invitaciones municipales (backend)

Commits siguientes a la reorganización: `81d8d85` (`feat(backend): implementar invitaciones municipales seguras`) y `0bb0ca3` (runner/verificaciones PostgreSQL y SMTP aislados).

- Cinco operaciones bajo `/api/v1`: emitir, listar paginado, consultar una invitación, revocar y canjear. La emisión no crea `User`; el canje autenticado requiere `CITIZEN` y correo verificado coincidente y conserva permisos previos.
- Roles invitables globales `OPERATOR`/`ADMIN` y departamentales `TECHNICIAN`/`DEPARTMENT_COORDINATOR`. El departamento debe existir y permanecer activo. Emisión/consulta/listado/revocación requieren `ADMIN` activo y verificado.
- Migración **V2** para `departments`, `department_memberships`, `staff_invitations` y `audit_events`, manteniendo V1 intacta. UUIDv7, restricciones `CHECK`, FK `RESTRICT`, índices y unicidad parcial de pertenencia activa. El estado de invitación se deriva de las fechas.
- Códigos de 256 bits Base64URL, protegidos con HMAC-SHA256 y secreto independiente del JWT y de verificación. Vigencia por defecto de siete días (configurable 1..30). No se expone código ni hash en respuestas administrativas, SQL o auditoría.
- Servicio único de transacciones: bloqueos de usuario → invitación → departamento; validación de cuenta/JWT/rol/email/permisos, concesión y auditoría atómicas. La emisión utiliza `StaffInvitationRequested` y `StaffInvitationEmailListener` para SMTP **después del commit**; no hay outbox/reintentos ni garantía de recepción.
- Canje con cuotas independientes por usuario (10/900 s) e IP (30/900 s) y protección de cuerpo de 16 KiB. Respuestas de error uniformes `ProblemDetail` y `429 Retry-After`; consulta paginada `PageMetadata`.
- OpenAPI modular **0.5.0**: retirada del diseño `/auth/staff-registrations` y de la respuesta con secreto, nuevas respuestas/DTO y GET individual. El bundle `openapi.yaml` y el HTML se generan desde fuentes Redocly.
- Tests con JUnit/MVC y Testcontainers PostgreSQL 18; el informe histórico describe además un runner HTTP con JAR, PostgreSQL `tmpfs`, Mailpit y fixtures sintéticos, sin Neon. **Los archivos de ese runner no aparecen en el repositorio**, por lo que no se puede dar por reproducible en el árbol actual.
- Sin frontend de invitaciones, bootstrap productivo del primer ADMIN, retirada de permisos, CRUD de Catálogos/equipos, SMTP público, despliegue real ni migración de Neon. Ver [ADR-007](docs/adr/ADR-007-invitaciones-personal.md), [API](docs/api/README.md) y [Desarrollo](docs/development.md).

### 2026-10-31 — Documentación y diagramas sincronizados

Documentación de la entrega `56fc44d`:

- Actualizadas arquitectura y desarrollo para reflejar el monolito **modular**, los paquetes y la nueva ubicación de las pruebas.
- Fuentes `.drawio` y SVG de C4, ER02, ER03 y clases simplificadas **ya actualizadas** para la implementación, la auditoría, el correo y el alcance de fotografías. Se elimina la excepción gráfica y las indicaciones de cambios manuales pendientes.
- Redistribuida la información del informe temporal de Invitaciones entre documentos **ya existentes**: [ADR-007](docs/adr/ADR-007-invitaciones-personal.md) (decisiones funcionales), [API](docs/api/README.md) (contrato), [Desarrollo](docs/development.md) (pruebas y diagnóstico), [Arquitectura](docs/architecture.md) (componentes) y [Despliegue](docs/deployment.md) (riesgos). No se mantiene un documento independiente ni referencias al informe temporal de Codex.
- Actualizados índices y referencias cruzadas del README, API, ADR y guías. Se distingue el último contrato OpenAPI `0.5.0` del diseño histórico `0.2.0`/`0.3.0`/`0.4.0`.

### Evidencia de validación de la entrega original (30/10/2026)

- **`BUILD SUCCESS`: 90 pruebas superadas (48 unitarias/MVC y 42 IT)**, sin fallos ni omisiones; integración: `AuthenticationPostgresIT=8`, `EmailVerificationPostgresIT=12`, `StaffInvitationPostgresIT=22`. Flyway V1/V2 y Hibernate `validate` en PostgreSQL 18 efímero, Java 25/Spring Boot 4.1.2. La reorganización precede a la implementación y al commit de pruebas según Git; se trata de validaciones **ya completadas** en la entrega.
- El flujo HTTP aislado con backend, PostgreSQL/Mailpit registró y verificó usuarios, emitió y canjeó permisos globales/departamentales, comprobó JWT previo, estados, auditoría, cuotas, duplicados, limpieza de cuenta pendiente, ausencia de códigos en respuestas y `Location`; terminó correctamente.
- Lint, bundle y build-docs de Redocly `0.5.0` completados sin errores y con dos avisos conocidos (`info.license` sin definir y servidor localhost). Se registraron además `git diff --check` y revisión de enlaces.
- Mailpit valida captura SMTP local, **no** entrega en Internet. `NeonConnectivityIT` no se ejecutó en esas suites; V1/V2 no constan aplicadas sobre Neon `development`.

## 2026-10-28 — Verificación de correo y transporte SMTP (implementación local)

- Implementados `POST /api/v1/auth/email-verifications/confirm` (`204`) y `/resend` (`202`, `204` o `410` según estado), ampliando los tres POST anteriores de auth a cinco. Registro inicial devuelve `201 TokenDTO` con JWT de permisos limitados.
- Entidad y tabla `EmailVerification` incorporadas a **V1 antes de su primer despliegue**. Código decimal de ocho dígitos protegido por HMAC distinto de JWT, caducidad máxima de diez minutos y cuenta pendiente limitada a 24 horas.
- Revalidación `emailVerified` desde PostgreSQL en peticiones protegidas y `403 EMAIL_NOT_VERIFIED` fuera de excepciones de auth; mismo JWT funciona al confirmar.
- Transporte `EmailSender`/`SmtpEmailSender`, listener `AFTER_COMMIT`, Mailpit en Compose y timeouts SMTP; los fallos de envío no revierten registro/reenvío y no existe outbox.
- Cuotas en memoria por usuario/IP y cuerpos de cinco POST con máximo 16 KiB. Limpieza horaria de códigos y cuentas sin verificar con lotes y `SKIP LOCKED`.
- Evidencia histórica: Codex comunicó **55 pruebas (35 unitarias/MVC + 20 PostgreSQL IT)**. Quedaban pendientes entrega SMTP externa, recuperación de contraseña, primera cuenta ADMIN, despliegue en Neon y evolución de la política de limpieza.

## Octubre de 2026 — Evolución histórica del diseño y Autenticación

### Implementación del tag Autenticación (27/10/2026)

- `POST /api/v1/auth/register` (`201`), `/auth/login` (`200`) y `/users/me/password-changes` (`204`); rol global base `CITIZEN`, email normalizado, preferencias por defecto, `emailVerified=false` y `tokenVersion=0`.
- Flyway V1 para `users`, `roles`, `user_roles` y, después, verificación. Cinco códigos de rol; roles globales y departamentales distinguidos mediante `RoleCode`, sin columna `Role.scope`.
- JWT HS256 de 7200 s (`sub`, `iat`, `exp`, `iss`, `ver`), BCrypt 12, autoridad y cuenta actual consultadas en BD, invalidación de JWT previos tras cambio de contraseña por versión.
- Cuotas de registro/login por IP y email, límite de cuerpo 16 KiB, `429 Retry-After`, errores `ProblemDetail`, protección de datos en logs, `503` para indisponibilidad tipada de DB.
- Evidencia histórica más temprana (25/10): 23 pruebas (16 unitarias/MVC + 7 PostgreSQL IT), anterior a la ampliación de correo y a los cambios siguientes; no extrapolarla a estados posteriores.

### Diseño y contrato original (octubre de 2026)

- Modelo de dominio v1 con relacional de cuatro páginas, catálogo simplificado de clases y C4 fuente `.drawio`; contrato OpenAPI 3.0.3 modular por tags y diseño _design-first_.
- OpenAPI `0.2.0` armonizó roles globales/departamentales, asignaciones, identificadores, sugerencias de duplicados y contextos; `0.3.0` fijó auth/JWT; `0.4.0` añadió verificación; `0.5.0` incorpora Invitaciones. Las referencias a versiones antiguas son **históricas**, no el contrato vigente.
- ADR-0005 (JWT), ADR-0007 (invitar personal), ADR-0009 (roles por ámbito), ADR-0010 (derivación/asignaciones) y ADR-0011 (UUIDv7); las entidades de negocio pendientes no se deben crear por aparecer en diagramas.
- Primera versión del backend Spring Boot, Expo Router/React Native Web, Dockerfiles de desarrollo y producción prevista, PostgreSQL/S3 Neon de desarrollo y documentación inicial.
- Conectividad histórica (15/10): Docker Compose conjunto, JDBC Neon PostgreSQL 18 y `HeadBucket` privado, **sin** acreditar operaciones S3 de contenido ni migraciones de autenticación a Neon.
- Frontend (13/10): comprobaciones TypeScript, ESLint, Expo Doctor 21/21 y exportación web superadas; no equivalen a pruebas funcionales de incidencias o dispositivos.

### Límites de aquellas versiones

Las entregas originales de Autenticación e Invitaciones no incluían administración de catálogos y usaban V1/V2. Departamentos y Categorías se incorporaron después y sus migraciones se consolidaron en la única V1 vigente, según las entradas del 02 y 03/11/2026. La aplicación de ese esquema consolidado en Neon sigue sin acreditarse; los pendientes funcionales actuales figuran al comienzo del documento.

## 2026-10-30 — Cierre técnico de departamentos (histórico de main)

- Completado el subconjunto Department del tag Catálogos: listado/detalle con correo verificado y creación/PATCH con ADMIN global; desactivación sin DELETE.
- UUIDv7 de Hibernate conforme al ADR-0011, PATCH con omisión diferenciada de null explícito, validación tras trim y bloqueo de fila para conservar cambios concurrentes.
- ProblemDetail común con códigos de departamentos; solo las violaciones de los índices únicos conocidos se traducen a 409. UUID mal formado devuelve 400.
- V2 y semillas conservadas; nuevas pruebas PostgreSQL aisladas para persistencia, restricciones, concurrencia y JWT real. Consulta actual de [catálogos municipales](docs/api/README.md#catálogos-municipales).
- Contrato modular y artefactos Redocly sincronizados; fuentes y exportaciones de Department actualizadas. Revisión visual manual completada posteriormente en diagrams.net: comprobadas las cuatro páginas del diagrama relacional y la página del diagrama de clases, sin textos cortados ni elementos solapados.

Esta entrada describe la rama de Departamentos antes de la consolidación; las semillas y el esquema se sustituyen por la decisión del 02/11/2026.
