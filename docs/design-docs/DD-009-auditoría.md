# DD-009 — Microservicio de auditoría

| Metadato                | Valor                                                                                                                                                                                                                                                                                    |
| ----------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Estado                  | Borrador, pendiente de validación por el cliente                                                                                                                                                                                                                                         |
| Autoría                 | Grupo 18 — Jorge García Galeote                                                                                                                                                                                                                                                          |
| Fecha / última revisión | 2026-12-03                                                                                                                                                                                                                                                                               |
| Iteración               | Incorporación de microservicios                                                                                                                                                                                                                                                          |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                                                                                     |
| Enlaces                 | [DD-006](DD-006-duplicados.md), [DD-007](DD-007-dashboard-municipal.md), [DD-008](DD-008-almacenamiento-imagenes.md), [PR #34](https://github.com/CeNtAuRoOo/urban-pulse-app/pull/34), [arquitectura](../architecture.md), [contrato API](../api/README.md), [pendientes](../pending.md) |

> Revisión técnica del diseño original de 30/11/2026, iniciada el 02/12/2026 y actualizada el 03/12/2026 tras incorporar los DD-005 a DD-008. Conserva la autoría original y el estado de borrador. Sustituye el acceso SQL a identidad y la validación JWT local por autenticación y contexto delegados mediante REST. Las evidencias de implementación, pruebas y limitaciones se recogen en el [documento de verificación](../../audit-service/docs/verification.md).

## 1. Resumen ejecutivo

Proponemos extraer el módulo de auditoría del backend de UrbanPulse a un microservicio con base de datos propia. El backend registrará los acontecimientos de negocio y los enviará a través de RabbitMQ; el nuevo servicio los almacenará y ofrecerá las consultas. El frontend accederá directamente a su API para cargar el historial de los reportes y el dashboard de auditores y administradores. Se mantendrá el sistema de identidad actual: el backend autentica y autoriza mediante un contrato REST interno restringido. Auditoría no accede a la base principal ni valida JWT ni comparte la clave HS256. Las consultas dependen síncronamente del backend; la ingesta asíncrona sigue siendo independiente. El principal reto es conservar las garantías de registro y autorización del historial sin hacer depender al backend de auditoría.

## 2. Contexto y problema

UrbanPulse parte de un monolito modular desarrollado con Java 25 y Spring Boot, un cliente Expo/React Native Web y PostgreSQL 18 con PostGIS. La auditoría se encuentra centralizada en el paquete `audit` del backend. La entidad `AuditEvent` y su repositorio permiten registrar acontecimientos de distintos módulos en la tabla `audit_events` de la base de datos principal.

Actualmente se registran el alta y la modificación de reportes, las revisiones, las respuestas a solicitudes de información, los cambios de prioridad, el alta y la baja de evidencias y las operaciones relativas a invitaciones de personal. Las decisiones departamentales y las transiciones disponen también de historiales de dominio. La publicación en Auditoría de reasociaciones, derivaciones, transferencias y otras operaciones administrativas sigue pendiente, según el [registro de pendientes](../pending.md) y la PR #34. Audit Service ya ofrece consulta general y estadísticas sobre los mensajes sintéticos recibidos. El dashboard queda pendiente.

Los eventos se guardan en la misma transacción que la operación correspondiente. Esto permite que, si se revierte una modificación, tampoco se conserve como realizada en auditoría. Al separar las bases de datos hay que mantener esa propiedad mediante otro mecanismo.

El módulo tiene además una responsabilidad funcional: `ReportService` pagina los hechos mediante `TrackingRepository` y recupera el detalle de los eventos locales de auditoría. Para reportes validados, incorpora la prioridad, las decisiones departamentales y las transiciones públicas desde `associatedAt`, inclusive. La primera derivación aparece una sola vez. La proyección del microservicio aún se limita a los hechos del reporte, la prioridad y las decisiones departamentales. El resultado aplica reglas de visibilidad y oculta los detalles internos que no corresponden al solicitante. Por tanto, trasladar la tabla a otra base de datos requiere adaptar también esta funcionalidad.

La ampliación del enunciado pide un microservicio de auditoría, una base independiente, un registro completo de cambios y un dashboard para auditores y administradores. No hemos identificado un problema de rendimiento que obligue a extraer este módulo. La separación permite trabajar con comunicación asíncrona, consistencia eventual y tolerancia a fallos, aunque añade complejidad al sistema.

Documentos relacionados:

- [DD-001 — Identidad](DD-001-identidad.md): autenticación, permisos vigentes e invitaciones.
- [DD-002 — Expediente](DD-002-expediente.md): separación de reportes e incidencias, concurrencia, reasociación e historial.
- [DD-003 — Evidencias](DD-003-evidencias.md): almacenamiento y registro de operaciones sobre evidencias.
- [DD-005 — Contexto urbano](DD-005-contexto-urbano.md): microservicio independiente y separación de datos; sus procesos no serán productores directos de auditoría en esta versión.
- [DD-006 — Duplicados y activos](DD-006-duplicados.md): reasociaciones y cambios de asociación con activos.
- [DD-007 — Dashboard municipal](DD-007-dashboard-municipal.md): indicadores operativos independientes del registro de auditoría.
- [DD-008 — Evidencias técnicas](DD-008-almacenamiento-imagenes.md): acontecimientos de alta y baja de fotografías del trabajo técnico.
- [ADR-005](../adr/ADR-005-jwt-spring-security.md), [ADR-006](../adr/ADR-006-flyway.md), [ADR-009](../adr/ADR-009-rbac-departamentos-equipos.md), [ADR-010](../adr/ADR-010-ciclo-vida-y-asignaciones.md), [ADR-011](../adr/ADR-011-identificadores-uuidv7.md) y [ADR-014](../adr/ADR-014-incidencias-concurrencia-historial.md).

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Centralizar en un servicio independiente la auditoría de UrbanPulse, con cobertura de las operaciones relevantes del dominio y capacidad para incorporar los hechos de tramitación ya persistidos.
- O2. Permitir reconstruir el ciclo de vida de una incidencia y relacionar sus acontecimientos con los reportes, usuarios y recursos afectados.
- O3. Mantener el registro de los acontecimientos de operaciones confirmadas aunque RabbitMQ o el servicio de auditoría estén temporalmente indisponibles.
- O4. Conservar el acceso al historial de reportes con los permisos y las restricciones de información actuales.
- O5. Proporcionar a los auditores y administradores una vista de consulta y análisis del registro de auditoría.
- O6. Permitir que ambos backends se ejecuten y desplieguen de forma independiente, sin llamadas síncronas para ingerir acontecimientos. Las consultas protegidas requieren llamadas REST al backend para autenticación, contexto y revalidación; su caída produce 503.

**No objetivos**

- N1. Sustituir el modelo de dominio actual por Event Sourcing ni trasladar al microservicio la lógica de tramitación de incidencias.
- N2. Registrar todas las peticiones HTTP, todos los accesos o todos los mensajes de diagnóstico. Los logs técnicos y la observabilidad cumplen otra función.
- N3. Incorporar en esta entrega un proveedor de identidad, un API Gateway o un sistema de autenticación de usuarios independiente del de UrbanPulse.
- N4. Implementar políticas automáticas de retención, archivado, reconciliación entre bases de datos o mecanismos criptográficos de inmutabilidad.
- N5. Precalcular estadísticas, introducir cachés distribuidas o definir un dashboard técnico de observabilidad completo.
- N6. Migrar datos reales de auditoría, puesto que la aplicación aún no está desplegada y los datos disponibles son de desarrollo.

El alcance incluye el servicio de auditoría, el adaptador de publicación del backend principal, RabbitMQ, la nueva base de datos, la adaptación del historial de reportes, el rol `AUDITOR`, el dashboard y los cambios de contratos y pruebas correspondientes. El servicio se diseña para la auditoría general de UrbanPulse, pero solo registrará los acontecimientos que produzcan las funcionalidades existentes o que se incorporen en las siguientes entregas. No se implementarán anticipadamente las fases de negocio que todavía no existen. La extracción de contexto urbano y el dashboard operativo se tratan en DD-005 y DD-007. Las altas y bajas de evidencias técnicas de DD-008 ya producen hechos locales. Su publicación en auditoría queda pendiente. Los hechos de asociación de activos se incorporarán al implementar DD-006.

## 4. Requisitos y drivers arquitectónicos

Los requisitos de partida son RF02 (roles y permisos), RF06 (consulta y seguimiento), RF12 (ciclo de vida) y RF18 (auditoría) de la descripción inicial del proyecto. Se añaden las condiciones de la ampliación del profesor. Los identificadores de esta tabla son locales al DD.

| ID     | Tipo        | Necesidad / escenario                                                                        | Criterio de aceptación y evidencia                                                                                                                                                          | Prioridad |
| ------ | ----------- | -------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------- |
| RF-A01 | Funcional   | Registrar las operaciones relevantes y las transiciones de estado de reportes e incidencias. | Los acontecimientos de las operaciones auditables implementadas pueden consultarse con su actor, recurso, fecha y cambios pertinentes.                                                      | Alta      |
| RF-A02 | Funcional   | Mantener la trazabilidad de reportes e incidencias, incluidas las reasociaciones.            | Se pueden localizar los hechos por sus UUID y recuperar origen y destino aunque se elimine una incidencia provisional.                                                                      | Alta      |
| RF-A03 | Funcional   | Consultar el historial funcional de un reporte.                                              | El titular y el personal autorizado reciben una proyección paginada que respeta las reglas de visibilidad del DD-002.                                                                       | Alta      |
| RF-A04 | Funcional   | Consultar y analizar la auditoría general.                                                   | `ADMIN` y `AUDITOR` disponen de listado, detalle, filtros e indicadores.                                                                                                                    | Alta      |
| RQ-A01 | Calidad     | Atomicidad local y entrega fiable.                                                           | Una transacción revertida no publica su evento; cada evento de las operaciones confirmadas aparece una sola vez en la BD de auditoría tras recuperarse de los fallos temporales ensayados.  | Alta      |
| RQ-A02 | Calidad     | Degradación controlada.                                                                      | Con auditoría o RabbitMQ detenidos, el backend puede completar operaciones mientras pueda persistir sus eventos pendientes. El detalle del reporte no depende de la consulta del historial. | Alta      |
| RQ-A03 | Calidad     | Control de acceso e integridad.                                                              | Los permisos se revalidan en las consultas; un usuario ajeno no obtiene información del reporte ni del registro general. No existen operaciones públicas de escritura de auditoría.         | Alta      |
| RQ-A04 | Calidad     | Independencia de ingesta y degradación de consultas.                                         | Con el backend detenido, auditoría arranca y consume mensajes publicados; consultas protegidas devuelven 503 sin permisos antiguos.                                                         | Alta      |
| RQ-A05 | Calidad     | Mantenibilidad y diagnóstico.                                                                | Cada servicio tiene sus propias dependencias, migraciones y pruebas. Se pueden identificar eventos pendientes y errores de procesamiento.                                                   | Media     |
| RC-A01 | Restricción | Microservicio y base de datos propios, UUID y paginación de lecturas masivas.                | Se verifica el despliegue y el contrato REST.                                                                                                                                               | Alta      |
| RC-A02 | Restricción | Alcance académico y reutilización del stack actual.                                          | La solución se ejecuta en Docker Compose y evita componentes sin una necesidad identificada.                                                                                                | Alta      |

La fiabilidad, la integridad y el control de acceso tienen prioridad sobre la inmediatez del historial. No se conocen todavía el volumen de carga esperado ni los recursos del entorno definitivo. Los objetivos cuantitativos de latencia, disponibilidad y recuperación se establecerán a partir de las mediciones y de las condiciones de despliegue que acuerde el equipo con el cliente.

## 5. Arquitectura actual y dependencias

El [C4 vigente](../diagrams/README.md) sitúa al frontend, el backend modular y PostgreSQL como los principales contenedores. El módulo `audit` no es un servicio desplegable. `ReportService`, `ProcessingService`, `AttachmentService` y `StaffInvitationService` dependen de su repositorio JPA. La tabla `audit_events` tiene una clave foránea a `users` y almacena los detalles en JSONB. El historial de reportes consulta esta tabla y `department_referrals` mediante el mismo repositorio.

La seguridad está centralizada en el backend. `JwtTokenService` emite JWT firmados con HS256; el token contiene la identidad y la versión de seguridad, pero no los roles. `DatabaseJwtAuthenticationConverter` comprueba en PostgreSQL el estado de la cuenta y sus permisos vigentes. La autorización de lectura de un reporte se completa mediante `ReportAccess`, que distingue titularidad, personal global, coordinación departamental y ejecución técnica vigente. Los roles del frontend no sustituyen estas comprobaciones.

Se deberá revisar también `IncidentRepository.needsArchive()`: su consulta considera, entre otros hechos, la existencia de registros en `audit_events` para conservar una incidencia de origen vacía tras una reasociación. Al retirar esa tabla, el criterio deberá depender de hechos locales de negocio. Se coordinará con DD-006 la conservación del origen cuando tenga una asociación con un activo, sin trasladarla automáticamente a la incidencia de destino. No se introducirá una consulta remota de auditoría durante la reasociación.

La separación de `Report` e `Incident` introducida por la PR #34 está incorporada en el backend. La adaptación del frontend y de los escenarios k6 al nuevo contrato es una dependencia de la integración del historial y del dashboard.

## 6. Alternativas consideradas

### Separación y comunicación

| Alternativa                                       | Ventajas                                                                                     | Inconvenientes                                                                                          |
| ------------------------------------------------- | -------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| Mantener la auditoría en el monolito              | Atomicidad local, consultas sencillas y menor coste operativo.                               | No cumple la separación exigida en la asignatura.                                                       |
| Microservicio con REST síncrono                   | Interfaz sencilla y resultado de escritura inmediato.                                        | Afecta a la latencia y disponibilidad del backend; la escritura de negocio y la remota no son atómicas. |
| Microservicio con envío REST asíncrono y Outbox   | Entrega recuperable sin mantener un broker adicional.                                        | El productor debe gestionar directamente los reintentos y la entrega al servicio receptor.              |
| Microservicio con RabbitMQ y Transactional Outbox | Desacoplamiento temporal, almacenamiento intermedio y aprendizaje de patrones de mensajería. | Introduce infraestructura adicional, duplicados potenciales y consistencia eventual.                    |

Elegimos RabbitMQ con Transactional Outbox. El envío REST asíncrono con Outbox también sería suficiente para el alcance actual, pero queremos trabajar con mensajería y evaluar el comportamiento de los componentes ante fallos. Una publicación directa antes o después del commit, incluso mediante `@Async`, deja ventanas de inconsistencia que no se aceptan para la auditoría. Se descartan las transacciones distribuidas por su complejidad y acoplamiento.

Entre las tecnologías de mensajería consideradas, Kafka facilita la reproducción y el procesamiento de flujos de eventos a gran escala; Redis Streams y NATS JetStream son otras alternativas con persistencia, y SQS/SNS permitiría delegar la infraestructura en AWS. No se necesitan actualmente las prestaciones de una plataforma de streaming ni se ha decidido adoptar servicios concretos de AWS. RabbitMQ encaja con el tipo de entrega requerido y se integra con Spring AMQP y Docker Compose.

### Tecnología y persistencia

Se mantiene Java 25 y Spring Boot frente a otras opciones como FastAPI, NestJS, Go o Quarkus. La reutilización del stack reduce el esfuerzo de desarrollo, las diferencias entre entornos y el mantenimiento de herramientas. El servicio será más pequeño que el backend principal y solo incorporará las dependencias necesarias. El modelo interno será modular, sin importar entidades de otros servicios.

Se elige PostgreSQL 18 frente a MongoDB y motores especializados en búsquedas o analítica (OpenSearch, ClickHouse). El registro tiene atributos comunes adecuados para un esquema relacional, detalles variables que pueden representarse mediante JSONB y necesidades de filtrado y agregación SQL. No existe una necesidad demostrada de introducir otro gestor. Una base propia dentro del mismo proyecto Neon ofrece independencia lógica y permite reutilizar las ramas de desarrollo y producción; un proyecto Neon separado daría mayor aislamiento de recursos y restauraciones a costa de gestionar más infraestructura. Un esquema adicional en la base principal no cumple la separación requerida.

### Historial, autenticación y acceso desde el frontend

| Alternativa                                         | Ventajas                                                                                      | Inconvenientes                                                                                       |
| --------------------------------------------------- | --------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| Mantener un historial funcional local independiente | Seguimiento disponible aunque falle auditoría; mantiene las consultas de dominio actuales.    | Duplica parte de los hechos y exige adaptar las fuentes del historial local.                         |
| Consultar auditoría desde el backend                | Centraliza los hechos y conserva un único punto de entrada para el historial.                 | Introduce una dependencia síncrona del backend respecto a auditoría.                                 |
| Consultar directamente auditoría desde el frontend  | Centraliza las lecturas del registro sin afectar a la disponibilidad del detalle del reporte. | El nuevo servicio debe implementar la autorización contextual y el historial puede mostrar retrasos. |

Elegimos la consulta directa desde el frontend y la autenticación delegada por REST al backend. Las API públicas existentes no proporcionan un contexto mínimo con capacidades explícitas y etiquetas acotadas; se incorpora un contrato interno que reutiliza DatabaseJwtAuthenticationConverter, IncidentAccess y ReportAccess. El diseño anterior de lectura SQL y validación JWT compartida queda descartado: acoplaba al esquema, duplicaba seguridad y entregaba la clave de firma a auditoría. Incluir roles en JWT afecta a revocación; un proveedor externo excede alcance. Aceptamos que las consultas dependan de disponibilidad y latencia del backend; no así la ingesta.

Un proxy inverso o API Gateway permitiría un punto de entrada común. Para la primera versión el cliente utilizará dos URL de API independientes; la necesidad de un proxy se revisará cuando se concrete el despliegue.

### Estadísticas

Hemos valorado las consultas SQL bajo demanda, las vistas materializadas y la actualización de agregados con cada inserción. Los precálculos añaden escrituras, complican el tratamiento de duplicados y solo resultan útiles para los filtros previstos. En la primera versión calcularemos las estadísticas bajo demanda. La base de datos realizará el filtrado y las agregaciones sobre el conjunto completo; el cliente podrá calcular porcentajes y otros valores sencillos sobre resultados agregados, no sobre una sola página de eventos. Si las consultas repetidas son costosas, valoraremos una caché que tenga en cuenta los filtros, el ámbito autorizado y la caducidad de los resultados.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

En el nivel de contexto (L1) se añade el actor Auditor, que consulta y analiza el registro de UrbanPulse. En el nivel de contenedores (L2) se añade una aplicación Spring Boot (`audit-service`), su base de datos PostgreSQL y RabbitMQ. El esquema muestra los nuevos contenedores y sus relaciones; los diagramas C4 del repositorio se actualizarán al implementar el cambio.

```mermaid
flowchart LR
    U[Usuarios de UrbanPulse] --> F[Frontend Expo]
    F -->|REST: dominio e identidad| B[Backend principal]
    F -->|REST: historial y auditoría| A[Audit Service]
    B -->|Lecturas y escrituras de dominio| P[(BD principal y Outbox)]
    B -->|Publicación asíncrona| Q[RabbitMQ]
    Q -->|Entrega de eventos| A
    A -->|REST: autenticación y contexto autorizado| B
    A -->|Persistencia y consultas| D[(BD auditoría)]
```

El backend principal conserva la lógica de negocio, la gestión de identidad y la generación de los acontecimientos. El microservicio recibe y valida los mensajes, persiste el registro, aplica los permisos de consulta y ofrece el historial y las estadísticas. La base principal será la fuente de verdad del estado del dominio y de los permisos actuales; la de auditoría, del registro de acontecimientos recibidos.

El microservicio tendrá su propio proyecto Maven y se ubicará en `audit-service/`, al mismo nivel que `backend/` y `frontend/`. Se organizará por responsabilidades de recepción, persistencia, consulta y seguridad, sin necesidad de reproducir la estructura completa del backend. Se utilizarán Spring Boot, Spring Web, Spring Security, Spring AMQP, PostgreSQL y Flyway. Se utiliza JDBC con NamedParameterJdbcTemplate, un único pool ordinario hacia la base propia y Flyway con credenciales distintas. No necesita PostGIS, SMTP ni almacenamiento de objetos.

### 7.2. Interfaces y contratos

**Escritura.** El backend principal será el único productor de eventos de auditoría en esta versión. Los módulos de negocio registrarán los hechos a través de una interfaz interna común, sin conocer el transporte ni el modelo de persistencia del receptor. El publicador se encargará de transmitirlos a RabbitMQ. No se expondrá una operación REST pública de creación de eventos.

Se adoptará un contrato JSON propio, documentado y versionado. Cada mensaje tendrá un identificador de evento generado en origen, tipo de acción, recurso afectado, actor cuando exista, instante de ocurrencia y detalles específicos. También incluirá las referencias a reporte e incidencia cuando sean aplicables. Se contemplarán la versión del contrato, el origen y un identificador de correlación. El formato definitivo, los campos obligatorios y las reglas por acción se definirán antes de integrar ambos servicios; no se compartirán entidades JPA ni DTO internos.

**Lectura.** El frontend será el único consumidor funcional de la API de auditoría. Utilizará el mismo token de acceso que en el backend principal, pero se dirigirá a la URL del nuevo servicio. Se proponen los siguientes recursos, sujetos a la revisión del contrato OpenAPI:

| Método y recurso                                            | Acceso                                                  | Finalidad                                                                     |
| ----------------------------------------------------------- | ------------------------------------------------------- | ----------------------------------------------------------------------------- |
| `GET /api/v1/reports/{reportId}/history`                    | Titular y personal con acceso según las reglas vigentes | Historial funcional del reporte, con proyección específica.                   |
| `GET /api/v1/audit-events`                                  | `ADMIN`, `AUDITOR`                                      | Listado general con filtros.                                                  |
| `GET /api/v1/audit-events/{eventId}`                        | `ADMIN`, `AUDITOR`                                      | Detalle de un acontecimiento.                                                 |
| `GET /api/v1/audit-events?incidentId=...` / `?reportId=...` | `ADMIN`, `AUDITOR`                                      | Consulta del historial completo del recurso, incluidas relaciones históricas. |
| `GET /api/v1/audit-statistics`                              | `ADMIN`, `AUDITOR`                                      | Indicadores y agrupaciones para el dashboard.                                 |

Aprovecharemos las rutas de historial y consulta administrativa que ya figuran en OpenAPI, aunque cambiará el servicio que las ofrece. Las consultas masivas utilizarán `page` (desde 1) y `pageSize`, con límites y metadatos compatibles con el contrato actual. Se aplicarán los filtros y permisos antes de paginar y calcular totales. El historial se ordenará por `occurredAt` y un identificador de desempate estable. Los filtros iniciales deberán cubrir al menos el rango temporal, el actor, el tipo de acción y las referencias de recurso. Los filtros adicionales dependerán de los datos que recoja cada evento.

El frontend cargará el detalle del reporte y su historial de manera independiente. Si falla la segunda petición, mostrará el detalle disponible y permitirá reintentar la consulta del historial. No se confundirá un error de consulta con un historial vacío. El dashboard de auditoría se integrará en la aplicación existente e incluirá una tabla, filtros, indicadores, gráficos y detalle cronológico. No requiere actualización en tiempo real; los datos se cargarán bajo demanda y podrán actualizarse manualmente. Las estadísticas concretas y el diseño de la interfaz se definirán durante la implementación. Una eventual exportación queda como ampliación, no como condición de la primera entrega.

**Contrato interno implementado.** GET /internal/v1/audit-access/me confirma userId, auditRead y securityRevision; GET /internal/v1/audit-access/reports/{reportId}/history-context autentica y autoriza en una sola llamada y devuelve incidencia actual, associatedAt, estado, versiones, includeIncidentEvents, identifyReporter y etiquetas mínimas. visibleReporter solo aparece si se permite identificar al titular. Las etiquetas actuales de destinos históricos se resuelven en lote, máximo 1000; no se consultan por evento. GET /internal/v1/audit-access/health comprueba proceso y base principal. [OpenAPI interno](../api/audit-internal/openapi.yaml).

Las rutas funcionales requieren Bearer original y X-UrbanPulse-Service-Key; la sonda solo clave técnica. No se devuelven entidades, emails, contraseñas ni pertenencias completas. El backend resuelve autorización con ReportAccess. Error de clave técnica es 403 SERVICE_FORBIDDEN interno y 503 de dependencia en auditoría; las denegaciones de usuario mantienen 401/403/404.

### 7.3. Modelo y gestión de datos

La base de auditoría almacenará una colección de acontecimientos de solo adición (_append-only_). Se mantendrá el modelo de una tabla genérica con columnas para los atributos comunes y JSONB para los detalles de cada acción. Los índices se definirán atendiendo a las consultas y filtros reales. No se utilizarán claves foráneas hacia la base principal ni se replicarán entidades completas como `Incident`, `Report` o `User`.

El UUIDv7 del evento se asignará en el productor y se conservará durante todos los reintentos. Los UUID de la incidencia y el reporte se mantendrán como referencias históricas, no como prueba de autorización. Se conservarán el instante de ocurrencia (siguiendo la semántica UTC de `BusinessTime` cuando corresponda) y el de recepción. No se exigirá un orden global de entrega ni se validará la secuencia de estados en el consumidor.

Los detalles registrarán preferentemente los valores anteriores y nuevos de los atributos modificados, junto con el motivo cuando proceda. Para algunas acciones bastará con una referencia o un conjunto reducido de datos. Se evitarán las copias completas de recursos y la información sensible innecesaria. Del actor se guardará su UUID, sin duplicar roles, nombres ni otros datos de identidad como regla general; las acciones automáticas podrán identificarse como acciones del sistema. Esto no garantiza conocer directamente el rol histórico utilizado por un usuario. Su reconstrucción dependería de disponer de un historial suficiente de permisos.

El catálogo de acontecimientos abarcará reportes (alta, corrección, revisión, respuesta y reasociación), incidencias (creación, clasificación, prioridad, cambios operativos, fusión o archivo), tramitación (derivación, transferencia y asignaciones, resolución y cierre), evidencias, invitaciones, usuarios y organización (incluidos cambios relevantes de permisos y pertenencias). Las futuras decisiones asistidas se incorporarán cuando existan. Se revisará el inventario con cada módulo durante la integración. El inventario incluye las altas y bajas de evidencias de trabajo implementadas en DD-008. Se incorporarán las asociaciones y retiradas de activos de DD-006 cuando estén disponibles. Los hechos compuestos, como una derivación que también modifica el estado, deberán tener una representación clara que permita mostrar cada hecho una sola vez en el historial funcional. Una reasociación conservará el UUID del reporte y los de origen y destino incluso si se elimina el origen provisional.

Para el historial del ciudadano se conservarán las reglas del DD-002: hechos visibles del reporte solicitado y, si está validado, los hechos comunicables de la incidencia actual desde `associatedAt` (incluido ese instante). El backend proporcionará por REST la asociación, estado y capacidades de acceso actuales; el contenido histórico se obtendrá de auditoría, incluyendo las derivaciones y transferencias que ahora se consultan en tablas de dominio. El receptor no interpretará el orden de llegada como estado actual del expediente. Las tablas de revisiones, transiciones y decisiones seguirán perteneciendo al dominio y no se eliminarán por el hecho de auditarlas.

La base de auditoría dispondrá de sus propias migraciones Flyway. En Neon se creará una base independiente dentro del proyecto actual, aprovechando las ramas de desarrollo y producción. Los esquemas y los historiales de Flyway son independientes por base de datos, aunque se comparta infraestructura de cómputo y se deba coordinar la restauración de una rama. Cada servicio tendrá credenciales propias. En desarrollo se utilizará un segundo contenedor PostgreSQL, sin necesidad de PostGIS.

Los acontecimientos se conservarán indefinidamente durante el proyecto académico. No habrá modificaciones ni eliminaciones desde la API. Si se necesita corregir un registro, se añadirá otro hecho que explique la corrección. La política aplicable a datos personales en un eventual despliegue real, así como los procedimientos de restauración y archivado, queda fuera de esta primera versión.

**Integración de tramitación en el productor**

El [inventario de hechos municipales](../pending.md#integración-municipal-de-auditoría) define la cobertura aprobada para el productor. El backend conserva las decisiones y transiciones locales para seguimiento y archivo. La autorización delegada ya funciona. La publicación mediante Outbox y la sustitución del historial local requieren integrar ambos contratos. El cálculo de métricas conserva la fecha del hecho, incluida la primera resolución. Los identificadores de correlación y las referencias a textos sensibles del inventario son requisitos para el productor futuro y quedan sujetos al esquema de mensajes que se acuerde. El seguimiento aplica el instante de asociación y la autorización vigente incluso si el hecho se recibió después de una revocación.

### 7.4. Fallos, concurrencia y resiliencia

Se aplicará el patrón [Transactional Outbox](https://microservices.io/patterns/data/transactional-outbox.html) en el backend principal:

```mermaid
sequenceDiagram
    participant F as Frontend
    participant B as Backend
    participant P as BD principal
    participant W as Publicador Outbox
    participant Q as RabbitMQ
    participant A as Audit Service
    participant D as BD auditoría
    F->>B: Operación de negocio
    B->>P: Cambio de dominio + evento pendiente
    P-->>B: Commit local
    B-->>F: Resultado de la operación
    W->>P: Obtener eventos pendientes
    W->>Q: Publicar evento persistente
    Q-->>W: Confirmación de publicación
    W->>P: Marcar como publicado tras verificar enrutamiento
    Q->>A: Entregar evento
    A->>D: Inserción idempotente
    D-->>A: Commit
    A-->>Q: Confirmación de consumo
```

El registro de la Outbox será parte de la misma transacción que la modificación de negocio. Si no puede persistirse, se revertirá la operación. Un publicador periódico (_Polling Publisher_) recuperará los acontecimientos pendientes y los enviará en segundo plano. Los mensajes se enviarán a colas duraderas, con persistencia, comprobación del enrutamiento y confirmaciones de publicación. Un evento no se marcará como publicado si el broker rechaza el mensaje, no se puede enrutar o su confirmación es incierta. La confirmación del broker no acredita todavía su almacenamiento en auditoría.

Se adopta entrega _at-least-once_ y un [consumidor idempotente](https://microservices.io/patterns/communication-style/idempotent-consumer.html). El consumidor confirmará el mensaje después de que se haya completado su transacción de persistencia. Si recibe de nuevo el mismo UUID con el mismo contenido, no se insertará una segunda fila; si el contenido difiere, se tratará como un conflicto de integridad. Los detalles de bloqueo o reserva de lotes, la limpieza de la Outbox y la configuración de los tiempos de publicación se definirán al implementar el publicador. La limpieza nunca retirará eventos pendientes de confirmación.

Los fallos temporales se tratarán con reintentos espaciados (backoff exponencial), evitando bucles de reentrega inmediata. Los mensajes incompatibles o que agoten su política de reintentos se aislarán en una Dead Letter Queue (DLQ), con posibilidad de inspección y reenvío controlado. Se comprobará la durabilidad de ese mecanismo; no se descartarán silenciosamente mensajes. No se implementará reconciliación automática entre el productor y el consumidor en esta entrega.

| Fallo                               | Comportamiento esperado                                                                                                                                                    |
| ----------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| RabbitMQ no disponible              | La operación de negocio continúa si puede guardar la Outbox. Los eventos esperan a que se recupere el broker.                                                              |
| Audit Service detenido              | Los mensajes permanecen pendientes en la infraestructura de entrega; el backend sigue atendiendo operaciones.                                                              |
| BD de auditoría no disponible       | El consumidor no confirma la persistencia; se reintenta o se aísla el mensaje según la política definida.                                                                  |
| Backend principal detenido          | Consultas protegidas devuelven 503; el proceso puede arrancar y consumir mensajes pendientes sin llamar al backend.                                                        |
| BD principal no disponible          | Las operaciones de negocio no pueden completarse. Auditoría puede consumir eventos ya publicados si su BD sigue disponible, pero no autorizar nuevas consultas protegidas. |
| Historial no disponible o retrasado | El detalle del reporte se mantiene independiente. El historial puede estar incompleto temporalmente debido a la consistencia eventual.                                     |
| Mensajes duplicados o desordenados  | Se conservan una sola vez y se ordenan para consulta según sus datos de ocurrencia. No se revalidan transiciones de negocio.                                               |

La garantía de recuperación se limita a fallos recuperables dentro de las condiciones de durabilidad de la base de datos y del broker. La destrucción de almacenamiento, la saturación prolongada de la Outbox o una restauración no coordinada pueden requerir intervención. No se afirma que la mensajería elimine cualquier posibilidad de pérdida de información.

La consulta sensible reutiliza el contexto obtenido por la cadena de seguridad, consulta la base propia y revalida por REST antes de responder. Si cambia un contexto todavía autorizado, descarta el resultado y repite como máximo una vez. Son dos llamadas estables o tres con repetición, sin autenticación inicial redundante. Una denegación o error nunca reutiliza permisos antiguos. RestClient tiene conexión 2s y lectura 3s por defecto, externalizadas entre 1ms y 30s; rechaza redirects y respuestas JSON ambiguas, incompletas o superiores a 64 KiB. No se añaden cachés, circuit breakers ni WebFlux.

### 7.5. Seguridad

El rol `AUDITOR` será global, incorporado al modelo de identidad existente y concedido mediante los mecanismos de gestión de permisos del backend. Por sí solo no concederá permisos de tramitación, acceso al dashboard municipal ni administración de usuarios. `ADMIN` y `AUDITOR` podrán consultar el registro general y sus estadísticas; la lectura ordinaria del historial se regirá por los permisos funcionales del reporte.

El microservicio conserva Spring Security y una autenticación delegada dentro de su cadena. El token es opaco: se reenvía exclusivamente en Authorization, sin validar firma, emitir tokens ni conservar clave JWT. El backend reutiliza su decodificador y DatabaseJwtAuthenticationConverter. La identidad técnica se comprueba por separado mediante AUDIT_SERVICE_KEY (mínimo 32 caracteres), no mediante el token del usuario. La interfaz interna queda deshabilitada con 503 si no se configura esa clave, sin alterar los contratos públicos.

Se elimina el acceso SQL a la base principal, las vistas de identidad, el segundo pool y su gestor transaccional. Auditoría conserva únicamente su PostgreSQL y un contrato REST mínimo de capacidades. El rol de ejecución audit_writer solo tiene SELECT/INSERT en audit_events; V2 retira permisos amplios heredados y por defecto, incluido acceso a Flyway o tablas futuras. Flyway usa credenciales de migración distintas. El Compose de desarrollo aún las entrega al proceso de arranque; el despliegue productivo deberá separar la migración y retirar el secreto elevado del proceso permanente.
Para todas las consultas protegidas se comprobará que la cuenta está activa, conserva el rol base `CITIZEN`, tiene el correo verificado y que la versión del token sigue vigente, según las reglas actuales. La autorización del historial exige además comprobar el acceso al recurso concreto:

- El titular del reporte y el personal global (`OPERATOR` o `ADMIN`) pueden consultar el historial funcional en los términos del DD-002. El coordinador departamental solo puede consultar reportes validados del departamento que coordina actualmente. El técnico puede consultar reportes validados mientras ejecute el trabajo individualmente o mediante un equipo elegible. Al perder la asignación conserva los permisos derivados de la titularidad o de otros roles.
- El solicitante no elige la incidencia asociada ni la fecha límite del historial: ambas se obtienen del contexto autorizado por el backend. No se utiliza una asociación histórica recibida por mensajería para autorizar una consulta.
- Se devolverá un DTO específico, con una lista cerrada de acciones y campos comunicables. Se ocultarán el actor municipal, las justificaciones internas y la identidad de otros informantes; los motivos de rechazo o de solicitud de información se mostrarán solo cuando lo permita el contrato funcional. Las lecturas por coordinación o ejecución técnica ocultan al titular ajeno. El registro general estará separado de esta proyección.
- La falta de autorización contextual y la inexistencia del reporte se tratarán de forma indistinguible (`404`), como en el backend actual. Se comprobarán los permisos vigentes en cada petición; un token inválido se rechazará con `401`, la falta de verificación de correo o de rol para auditoría general con `403` y la indisponibilidad o timeout del backend, su respuesta inválida o la caída de la base propia con `503`. No se reutilizarán autorizaciones antiguas como alternativa ante fallos.

El backend obtiene cuenta y contexto en una transacción local REPEATABLE READ. Al consultar dos bases distintas no hay una única instantánea transaccional; se revalida por REST el contexto completo antes de devolver información. Si las precondiciones cambian, se descartará el resultado y se repetirá la consulta de forma acotada o se devolverá un error. No se garantiza una instantánea distribuida ni se pueden revocar respuestas ya emitidas; se comprobará que una carrera no amplíe la visibilidad autorizada.

RabbitMQ utilizará credenciales técnicas diferenciadas para el productor y consumidor, con permisos limitados a la publicación y consumo correspondientes. La recepción de acontecimientos no dependerá de la autenticación de usuarios ni del acceso a la base principal. Los procesos de ingesta de DD-005 conservarán sus propios registros técnicos de actualización; no tendrán credenciales de productor de auditoría en esta primera versión. Los datos del actor contenidos en un mensaje proceden del backend autorizado, no de una petición de escritura del frontend. En producción las conexiones utilizarán TLS, y los orígenes CORS se configurarán explícitamente. Las respuestas protegidas no se almacenarán en cachés compartidas. Se evitará registrar tokens, credenciales o detalles personales innecesarios en los logs.

### 7.6. Operación y despliegue

Cada componente se empaquetará en su propia imagen Docker. El Compose de desarrollo incorporará el microservicio, su PostgreSQL y RabbitMQ, con la configuración de conexión y salud correspondiente. Los datos de auditoría y las colas deben sobrevivir a los reinicios durante los ensayos de recuperación; cuando se reinicie el entorno de datos completo, se coordinará la limpieza de bases, Outbox y mensajes para no mezclar ejecuciones de seed.

El despliegue definitivo está pendiente de las indicaciones del profesor. AWS es una posibilidad, pero no se fija todavía un servicio concreto de cómputo, de mensajería gestionada o de entrada HTTP. Se mantendrá el código independiente de esa elección, con configuración externa y credenciales por entorno. Neon continuará siendo el proveedor de persistencia previsto. Se aceptan inicialmente el cómputo compartido, los fallos comunes de infraestructura y la coordinación necesaria para restaurar las ramas de Neon. La suficiencia de recursos deberá comprobarse cuando se disponga del entorno definitivo.

Se crearán trabajos o workflows de GitHub Actions independientes por componente y se podrá añadir una comprobación conjunta del contrato y de la comunicación mediante Docker Compose. El contrato REST interno se versiona y verifica junto al backend. El Compose independiente usa un doble HTTP Node con tokens opacos fixture-\*, sin base de identidad de prueba; no es un proveedor real de identidad. BACKEND_BASE_URL, AUDIT_SERVICE_KEY, BACKEND_CONNECT_TIMEOUT y BACKEND_READ_TIMEOUT son configuración externa. Liveness comprueba proceso; queries requiere base propia y REST; ingestion requiere base propia, broker y consumidor.

La primera entrega incorporará mecanismos básicos para detectar fallos: logs de publicación y consumo, número y antigüedad de eventos pendientes y mensajes en DLQ. Se aplaza la instrumentación detallada con Micrometer, Prometheus y Grafana, las trazas distribuidas y el establecimiento de SLO cuantitativos. El dashboard funcional de auditoría no sustituye al futuro entorno de observabilidad técnica.

## 8. Decisiones y trade-offs

| Decisión propuesta                                                 | Beneficio                                                              | Coste / consecuencia                                                                      | ¿Requiere ADR?                                           |
| ------------------------------------------------------------------ | ---------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- | -------------------------------------------------------- |
| Extraer auditoría a un servicio Spring Boot con PostgreSQL propio. | Separación de responsabilidades y despliegue independiente.            | Más componentes que operar; no responde a una necesidad de escalado demostrada.           | Sí                                                       |
| Compartir proyecto Neon, no base de datos.                         | Reutiliza entornos y proveedor; migraciones independientes.            | Cómputo y restauración de rama compartidos.                                               | Actualizar ADR-002 y ADR-006 si procede                  |
| RabbitMQ, Transactional Outbox y consumidor idempotente.           | Registro recuperable sin dependencia síncrona del backend.             | Consistencia eventual, reintentos y gestión de mensajes.                                  | Sí                                                       |
| API de lectura directa desde el frontend.                          | El detalle y el historial pueden fallar de manera independiente.       | Dos URL y adaptación de contratos, permisos e interfaz.                                   | Sí, junto con la extracción                              |
| Autenticación y contexto delegados mediante REST restringido.      | Centraliza seguridad y elimina acceso SQL y clave HS256 en auditoría.  | Dependencia síncrona y dos comprobaciones por consulta; degradación 503 si falla backend. | Sí; revisar ADR-005 y ADR-009 sin declararlos aceptados. |
| Registro append-only, UUIDv7 y detalles JSONB.                     | Trazabilidad y flexibilidad sin replicar todo el dominio.              | Crecimiento del almacenamiento y ausencia de FK entre servicios.                          | Ampliar ADR-011 y ADR-014 cuando corresponda             |
| Agregaciones SQL bajo demanda.                                     | Simplicidad, filtros flexibles y ausencia de agregados inconsistentes. | Posible coste de consultas repetidas.                                                     | No inicialmente                                          |

Los ADR se redactarán una vez validado el diseño, sin dar por aceptadas las modificaciones a los ADR vigentes. La revisión elimina la excepción de acceso directo a datos ajenos. El acoplamiento se limita al contrato REST; no se comparte el esquema SQL ni se replican usuarios o permisos.

## 9. Plan de implementación y migración

La aplicación no dispone de datos reales que deban conservarse. Se realizarán dos entregas principales, sin mantener ambos sistemas de auditoría en paralelo de forma permanente ni diseñar una migración de producción.

1. **Microservicio de auditoría.** Crear una rama para `audit-service/`, definir el contrato de eventos y de consulta, preparar la base independiente, las migraciones, el consumidor RabbitMQ, la persistencia idempotente y las consultas. Implementar la seguridad del servicio mediante el contrato REST interno acordado, utilizando datos de prueba o dobles mientras no esté integrado el backend. Incorporar las pruebas y la configuración local necesarias.
2. **Integración con el backend.** En una segunda rama, incorporar la Outbox y el publicador, revisar la cobertura de auditoría de los módulos existentes, implementar los nuevos acontecimientos de reasociación, derivación y demás operaciones acordadas, y retirar la entidad y el repositorio de auditoría antiguos. Adaptar `needsArchive()` y conservar las reglas de negocio locales. Incorporar `AUDITOR` a la gestión de identidad. Los endpoints internos mínimos ya pertenecen a la primera entrega revisada; no requieren vistas SQL para auditoría. El historial dejará de ofrecerse desde el backend principal y pasará a la API de auditoría.

La integración del frontend podrá realizarse dentro de la segunda entrega o en una rama posterior, una vez esté adaptado al nuevo modelo Report/Incident. Se actualizará la configuración de las URL, el cliente de historial, los permisos de navegación y el dashboard. No se dará por completada la integración funcional hasta que el frontend consuma el nuevo servicio y se hayan actualizado los contratos y las pruebas de extremo a extremo.

Los registros sintéticos de auditoría del seed principal se trasladarán al nuevo servicio. Los fixtures deberán utilizar los mismos UUID y asociaciones que el seed del dominio, incluidos los usuarios de prueba y sus roles. Se coordinará el orden de inicialización o se utilizarán identificadores reproducibles. Las bases descartables del desarrollo se recrearán conforme a la política vigente de migraciones, sin aplicar cambios destructivos a una base que contenga información que se deba conservar. Antes de retirar la antigua ruta de historial y tabla se comprobará que todos sus consumidores han sido adaptados.

En caso de que la integración falle, se podrá regresar a la revisión anterior del repositorio y reconstruir el entorno descartable. No se promete una reversión sin pérdida de datos para un entorno productivo, que requeriría su propio plan. Se actualizarán C4, OpenAPI, los ADR afectados, el DD-001, el DD-002, las instrucciones de desarrollo y el registro de pendientes.

## 10. Estrategia de verificación y evaluación

Se mantendrán las herramientas actuales de pruebas del proyecto, con integración contra PostgreSQL y RabbitMQ reales en contenedores cuando sea necesario. Los siguientes criterios son funcionales y de integridad; no son SLO de producción ni mediciones ya realizadas.

| Requisito      | Prueba / experimento                                                                                             | Entorno y datos                                          | Criterio                                                                                                             | Evidencia esperada                                                       |
| -------------- | ---------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------ |
| RF-A01, RF-A02 | Ejecutar operaciones auditables, incluida una reasociación que elimine el origen provisional.                    | Compose o integración; datos sintéticos.                 | Actor, instante, referencias y modificaciones esperadas; trazabilidad de origen y destino.                           | Consultas y pruebas de integración.                                      |
| RQ-A01         | Forzar rollback del cambio de negocio o de la Outbox.                                                            | Integración PostgreSQL.                                  | No aparece un evento válido de una modificación revertida.                                                           | Aserciones sobre dominio, Outbox y auditoría.                            |
| RQ-A01, RQ-A02 | Detener RabbitMQ o auditoría, ejecutar un conjunto conocido de operaciones y restaurar el componente.            | Compose; base y colas persistentes durante la prueba.    | Todos los UUID esperados se recuperan, sin duplicados.                                                               | Comparación de identificadores antes y después.                          |
| RQ-A01         | Repetir mensajes, simular pérdida de confirmación y enviar eventos desordenados.                                 | Integración RabbitMQ y PostgreSQL.                       | Una fila por UUID, conflicto si cambia el contenido y ordenación cronológica de consulta.                            | Pruebas y estado de colas.                                               |
| RF-A03, RQ-A03 | Consultar reportes propios y ajenos, reasociados, pendientes y validados, incluyendo coordinación y ejecución técnica. | Pruebas API; fixtures de varias cuentas y departamentos. | Permisos, redacción, `associatedAt`, ausencia de duplicados y paginación equivalentes al historial anterior.         | Pruebas de regresión; comparación de respuestas.                         |
| RF-A03, RQ-A03 | Reasociar o cambiar permisos durante las consultas; revocar el token o desactivar la cuenta.                     | Integración REST y base propia.                          | Las nuevas consultas respetan el estado vigente; no se amplía la visibilidad por datos obsoletos.                    | Pruebas de concurrencia y autorización.                                  |
| RF-A04, RQ-A03 | Consultar listado, detalle y estadísticas como `ADMIN`, `AUDITOR` y otros roles.                                 | Integración API y frontend.                              | Acceso según rol; totales y filtros correctos; no hay escritura pública.                                             | Pruebas de contrato y seguridad.                                         |
| RQ-A03         | Invocar contrato interno sin identidad técnica o con token inválido; probar respuestas incompletas.              | Backend real y doble HTTP.                               | Rechazo seguro; auditoría no tiene conexión a la base principal.                                                     | Pruebas de seguridad y contrato.                                         |
| RQ-A04         | Detener el backend, reiniciar auditoría, publicar un evento y recuperar el backend.                              | Docker Compose, RabbitMQ y PostgreSQL.                   | La ingesta permanece operativa, las consultas devuelven 503 y el evento puede consultarse tras recuperar el backend. | Pruebas HTTP, confirmaciones de RabbitMQ y comprobación de persistencia. |
| RQ-A02, RF-A03 | Detener auditoría y abrir el detalle de un reporte.                                                              | Frontend y Compose.                                      | El detalle funciona; el historial indica que no se ha podido cargar.                                                 | Prueba de interfaz.                                                      |
| RQ-A05         | Provocar un mensaje inválido y comprobar las señales operativas.                                                 | Integración RabbitMQ.                                    | El mensaje se aísla y puede identificarse y recuperarse de forma controlada.                                         | Logs, estado de Outbox y DLQ.                                            |

Se definirán posteriormente los experimentos de carga con k6 para comparar la latencia del backend antes y después de incorporar la Outbox, el retraso de ingestión y el coste de las consultas de historial y estadísticas. Los indicadores y umbrales de aceptación cuantitativos se fijarán con datos del entorno definitivo. La analítica operativa del DD-007 seguirá consultando la base de dominio; no dependerá de la disponibilidad de este servicio. Las pruebas locales no acreditan por sí solas la disponibilidad, el aislamiento de infraestructura ni la recuperación de datos en Neon o en el futuro despliegue cloud.

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo             | Descripción                                                                                                                                           | Impacto                                                                         | Acción y responsable                                                                          |
| --- | ---------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| R-1 | Riesgo           | Dependencia REST síncrona para consultas protegidas.                                                                                                  | Caída o timeout del backend impide consultar auditoría.                         | Equipo: timeouts, 503 seguro, sin caché; ingesta independiente.                               |
| R-2 | Riesgo           | Credencial técnica compartida entre servicios, independiente de JWT.                                                                                  | Su filtración permite invocar el contrato interno, que aún exige Bearer válido. | Equipo: HTTPS, red restringida y rotación coordinada; auditoría no posee la clave HS256.      |
| R-3 | Riesgo           | El historial utiliza dos bases y recibe hechos de forma eventual.                                                                                     | Retraso visible o autorización inconsistente durante una reasociación.          | Equipo: consultar contexto vigente, aplicar proyección cerrada y verificar carreras.          |
| R-4 | Riesgo           | Fallos de enrutamiento, persistencia o agotamiento de recursos de mensajería.                                                                         | Acumulación de pendientes o pérdida si falla el almacenamiento duradero.        | Equipo: confirmaciones, DLQ, monitorización básica y ensayos de recuperación.                 |
| R-5 | Riesgo           | Neon comparte recursos y restauraciones por rama.                                                                                                     | Una degradación o restauración puede afectar a varias bases.                    | Equipo: coordinar recuperación y medir consumo antes del despliegue.                          |
| R-6 | Riesgo           | La cobertura de eventos depende de las operaciones que los módulos registren.                                                                         | Pueden existir cambios de dominio no auditados.                                 | Equipo backend: inventario de operaciones y pruebas de cobertura en la segunda rama.          |
| H-1 | Hipótesis        | PostgreSQL y las agregaciones bajo demanda son suficientes para el volumen académico.                                                                 | Podría requerirse optimización de índices o caché.                              | Equipo: medir consultas y evaluar optimizaciones según resultados.                            |
| Q-1 | Cuestión abierta | Contrato exacto, inventario de acciones, campos, índices y filtros.                                                                                   | Condiciona productor, consumidor e interfaz.                                    | Definir durante la implementación antes de integrar ambos servicios.                          |
| Q-2 | Cuestión abierta | Validación del contrato REST y coordinación de revalidación entre servicios y regla local que sustituye el criterio de auditoría de `needsArchive()`. | Seguridad del historial y conservación de referencias.                          | Resolver y probar en la integración del backend.                                              |
| Q-3 | Cuestión abierta | Intervalos, lotes, reintentos, concurrencia del publicador, limpieza de Outbox y configuración de DLQ.                                                | Latencia y recuperación.                                                        | Resolver en implementación, con pruebas de fallos.                                            |
| Q-4 | Cuestión abierta | Indicadores concretos, posible caché y exportación.                                                                                                   | Experiencia de auditores y coste de consultas.                                  | Definir durante el desarrollo del dashboard; caché y exportación son ampliaciones opcionales. |
| Q-5 | Cuestión abierta | Infraestructura cloud, entrada HTTP común, copias de seguridad y restauración.                                                                        | Operación y costes.                                                             | Acordar con el equipo y profesor al definir el despliegue.                                    |
| Q-6 | Cuestión abierta | SLI, SLO cuantitativos e instrumentación avanzada.                                                                                                    | Evaluación de atributos de calidad.                                             | Definir con mediciones y carga acordadas.                                                     |
| Q-7 | Cuestión abierta | Retención y privacidad en un eventual entorno con datos reales.                                                                                       | Conservación de identificadores personales e históricos.                        | Revisar antes de cualquier uso no académico.                                                  |

## 12. Revisión y resultado

Hemos optado por trasladar las consultas de historial al microservicio y centralizar la autenticación y autorización en el backend mediante REST restringido. El diseño reserva al backend la publicación de eventos de negocio. La primera entrega usa un publicador de pruebas. Se aplazan el precálculo de estadísticas, la caché, la reconciliación automática y la configuración avanzada de observabilidad y despliegue.

La propuesta queda pendiente de revisión por el equipo y validación por el cliente. Los ADR afectados se actualizarán al aprobar el diseño y las diferencias respecto a la propuesta se documentarán durante el desarrollo. Las comprobaciones ejecutadas, sus resultados y límites se documentan en [verificación](../../audit-service/docs/verification.md). No acreditan la publicación real de negocio ni integración frontend, todavía pendientes.

## Nota de implementación de auditoría · 15/12/2026

Se han implementado productor v2, Outbox, consumo, autorización delegada, AUDITOR, historial por reporte y panel. Tras comparar seis historiales se retiraron los escritores y la consulta locales. V4 retira la tabla antigua y exige confirmación de archivo si contiene filas. Los apartados de contexto y planificación conservan la situación de partida. Esta nota no cambia la autoría ni el estado de validación del diseño. [Decisiones de integración](../../audit-service/docs/integration.md) · [Pruebas](../../audit-service/docs/verification-integration.md).
