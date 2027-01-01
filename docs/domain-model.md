# Modelo de dominio UrbanPulse: diseño v1 y módulos implementados

> La migración inicial V1 contiene 23 tablas de dominio en `public`, sin contar las de extensiones, Flyway o desarrollo. Incluye PostGIS, las funciones del mapa provincial, `audit_outbox` y el rol `AUDITOR`. La base independiente de auditoría llega a V4. [Propiedad y entrega](adr/ADR-019-auditoria-integrada.md). La [matriz de requisitos](pending.md#trazabilidad-de-requisitos) recoge la cobertura de RF01–RF26.

## Ciclo de la incidencia

1. **Registro y seguimiento.** El informante crea un [reporte geolocalizado](design-docs/DD-002-expediente.md) que abre una incidencia operativa. Puede adjuntar [fotografías privadas](design-docs/DD-008-almacenamiento-imagenes.md), consultar sus reportes y el historial y corregirlos mientras su estado lo permita. Identidad y los catálogos determinan los permisos y la clasificación disponible.
2. **Revisión municipal.** El personal justifica sus decisiones, puede pedir información al informante y fija la prioridad manual. La reasociación conserva cada reporte y su identidad. La derivación incorpora el expediente a la bandeja del departamento responsable.
3. **Trabajo y supervisión.** El departamento administra sus equipos y adscripciones históricas. Asigna el trabajo a un técnico o equipo, que puede aceptarlo, iniciarlo y resolverlo. La supervisión permite reabrir o cerrar la incidencia resuelta. El expediente conserva los destinatarios y el historial de cada asignación.
4. **Contexto y seguimiento transversal.** El mapa provincial muestra la información autorizada y el catálogo urbano admite búsquedas independientes. El alta funciona aunque no estén disponibles los proveedores externos. La asociación de fuentes a expedientes, las notificaciones, los indicadores y la asistencia requieren [contratos y datos propios](pending.md#funcionalidad).

## 1. Fuentes y criterio de interpretación

El modelo relaciona los [requisitos RF01–RF26](pending.md#trazabilidad-de-requisitos), los [ADR](adr/README.md), el [contrato OpenAPI 0.11.0](api/README.md), las entidades JPA y las migraciones SQL.

Una **entidad de dominio** expresa identidad y reglas de negocio; una **entidad JPA** representa persistencia efectivamente implementada y un **DTO** representa datos intercambiables de la API. No se deben confundir. Una clase puede figurar en el diagrama sin código Java ni tabla; el YAML puede definir rutas de diseño que todavía no responden en la aplicación.

## 2. Los diagramas y sus funciones

- [C4 de contexto](diagrams/c4-context.mmd) y [contenedores](diagrams/c4-containers.mmd) sitúan los actores, los tres servicios, el broker, el correo y el almacenamiento privado de fotografías.
- [ER01](diagrams/relacional-01-incidencias.mmd) describe la relación entre expediente y reportes. [ER02](diagrams/relacional-02-tramitacion.mmd) detalla la tramitación y el trabajo. [ER03](diagrams/relacional-03-organizacion.mmd) recoge identidad, invitaciones, departamentos y equipos.
- [ER04](diagrams/relacional-04-contexto.mmd) distingue el catálogo espacial vigente de las propuestas de contexto. [ER05](diagrams/relacional-05-respuestas.mmd) amplía las respuestas a solicitudes de información.
- [ER06](diagrams/relacional-06-auditoria.mmd) describe los dos almacenes y el mensaje de auditoría. Las [secuencias](diagrams/README.md#clases-y-secuencias) explican la entrega y la autorización delegada.
- El [catálogo de clases simplificadas](diagrams/clases-simplificado.mmd) reúne entidades, enumeraciones, embebidos y DTO. Las relaciones y claves se documentan en las vistas ER.

El [inventario de diagramas](diagrams/README.md) enlaza las fuentes Mermaid y explica cómo generar los SVG locales. [Seguimiento gráfico O04](pending.md#o04).

## 3. Conceptos principales y estado

### 3.1. Reporte ciudadano e incidencia operativa

Cada alta crea `Report` e `Incident` con UUIDv7 distintos. El reporte pertenece a un único expediente y conserva su informante, texto, coordenadas, revisión y fotografías. `associatedAt` identifica el comienzo de su asociación vigente. El expediente conserva la posición operativa tomada en el alta, la categoría común, la prioridad y el departamento responsable. La corrección de coordenadas individuales mantiene la posición del expediente.

Un expediente operativo tiene al menos un reporte. Puede continuar en `PENDING` con todos rechazados. El traslado del único reporte elimina el origen provisional si solo hubo alta. Si hay historial operativo, por ejemplo un comentario interno, se archiva vacío con `mergedInto` apuntando al destino. [Regla de archivo](design-docs/DD-002-expediente.md#escrituras-y-precondiciones). Los listados y mapas excluyen esas filas.

Report e Incident conservan sus propias fechas y versiones. Una corrección individual efectiva avanza Report.updatedAt y Report.version. Una reclasificación aislada avanza únicamente Incident, aunque modifica la proyección y la ETag del reporte. La reasociación fija associatedAt, que las correcciones posteriores conservan.

#### Catálogo Category

Su finalidad es clasificar incidencias y contiene únicamente `id` UUIDv7 de Hibernate, `name`, `description` nullable y `active`. V1 crea `categories` sin semillas; V1 incluye la FK opcional desde Incident. No tiene `code`, `createdAt` ni `updatedAt`: las fechas no son necesarias para las operaciones contratadas ni sustituyen la [cobertura parcial de RF18](pending.md#f10).

El nombre se normaliza con `trim()`, conserva espacios interiores y admite 2–100 puntos de código Unicode; no puede estar en blanco. La descripción, sin recortar, admite hasta 500. `CodePointLength` cuenta puntos de código, en lugar de unidades UTF-16, para coincidir con PostgreSQL y OpenAPI. V1 usa `name VARCHAR(100) NOT NULL`, `description VARCHAR(500)` nullable y `active BOOLEAN NOT NULL DEFAULT true`; sus restricciones también exigen nombre recortado y no blanco en inserciones SQL externas. El índice único `lower(name)` incluye filas inactivas. Las comprobaciones preventivas del repositorio usan el mismo `lower`, evitando diferencias de conversión de mayúsculas. No se normalizan acentos ni formas Unicode equivalentes.

La creación admite descripción ausente y activa la categoría por defecto. Desactivación y reactivación conservan UUID y nombre reservado; no hay borrado. Mantener el propio nombre o cambiar solo sus mayúsculas no produce conflicto consigo misma. El [contrato HTTP](api/README.md#catálogos-municipales) define omisión/null, actualización parcial y orden del listado; la unicidad en PostgreSQL también se aplica a las escrituras concurrentes.

La relación implementada es **Category 0..N Incident; cada Incident tiene 0..1 Category**. Una categoría recibida debe existir y estar activa; su desactivación posterior conserva las referencias históricas. Los [diagramas ER01 y de clases](diagrams/README.md) recogen nulabilidad y restricciones de Category; la integración con incidencias utiliza la entidad y el catálogo existentes.

### 3.2. Identidad, roles y organización — parcialmente implementado

| Concepto                       | Regla o responsabilidad                                                                                                                   | Estado                                              |
| ------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
| `User`                         | Una cuenta por email normalizado; rol base `CITIZEN`, `emailVerified=false` al registrarse, `tokenVersion` y preferencias de notificación | JPA y V1 implementados                              |
| `Role`, `RoleCode`, `UserRole` | `CITIZEN`, `OPERATOR`, `ADMIN` y `AUDITOR` globales. La asociación tiene clave compuesta | V1 |
| `EmailVerification`            | Código de ocho dígitos protegido por HMAC, caducidad, intentos y limpieza de cuentas pendientes                                           | JPA y V1 implementados                              |
| `StaffInvitation`              | Autorización temporal ligada a email para obtener un rol; no concede permisos antes del canje                                             | JPA y V1 implementados                              |
| `Department`                   | Nombre y código únicos, descripción, estado y fechas                                                                                      | JPA, V1 y administración implementados; sin DELETE  |
| `DepartmentMembership`         | Permiso departamental `TECHNICIAN` o `DEPARTMENT_COORDINATOR`, con inicio, fin opcional e historial                                       | Alta interna y retirada administrativa por episodio |
| `Team`/`TeamMembership`        | Equipos estables e historial de pertenencias/adscripciones                                                                                | Catálogo y adscripciones históricas en V1           |
| `audit_outbox` | Hecho y datos mutables de entrega. Registro JDBC en la transacción municipal | V1 |
| `AuditMessage` | Sobre v1/v2 con UUID, referencias lógicas y datos de la acción | Contrato del productor y el consumidor |
| `audit_events` | Registro consultable vía REST. Un UUID por acontecimiento | JDBC en auditoría |

**Ámbitos y autorización:** `OPERATOR` actúa transversalmente en operaciones globales de revisión y prioridad; `ADMIN` es global. `AUDITOR` habilita las consultas generales de auditoría sin dar acceso al expediente. La coordinación vigente de un departamento activo permite leer sus expedientes y reportes validados. Una pertenencia técnica por sí sola no concede estas operaciones. Un usuario puede conservar `CITIZEN` y sumar permisos. Los roles globales vigentes se leen desde PostgreSQL en cada petición con JWT, que por sí solo **no** incorpora los permisos como fuente de verdad.

Un equipo conserva su departamento, incluso cuando se desactiva. La unicidad del código y del nombre comprende los equipos inactivos del mismo departamento. La desactivación conserva las adscripciones abiertas. Al reactivar, cada consulta recalcula la elegibilidad con la cuenta activa y verificada, el rol base, el episodio técnico vigente y el estado del departamento. Un equipo vacío puede figurar en el catálogo.

La coordinación puede finalizar una adscripción al equipo. Solo ADMIN puede revocar el permiso departamental. La revocación registra al responsable y cierra en el mismo instante todas las adscripciones abiertas de ese episodio. Una asignación individual activa o un equipo con trabajo que se quedaría sin técnicos elegibles impiden la operación completa. Otro episodio del mismo titular conserva sus permisos. Un nuevo ingreso requiere nuevas adscripciones.

Los listados por página aplican filtros antes del límite y del total en una transacción de lectura repetible. El titular y ADMIN recorren los episodios mediante [recursos paginados por cursor](api/README.md#identidad-y-permisos). El detalle de cuenta y la sesión exponen roles globales y omiten estas colecciones. ADMIN y OPERATOR consultan el catálogo histórico. La coordinación lo consulta y administra dentro de su departamento activo. En un departamento inactivo solo se admite la retirada administrativa del permiso.

### 3.3. Tramitación — revisión, distribución y ejecución

`ReportStatus` admite `REPORTED`, `AWAITING_INFORMATION`, `VALIDATED` y `REJECTED`. El personal global puede revisar reportes ajenos. Cada solicitud solo admite una respuesta de su informante. La primera validación confirma una categoría activa. Las siguientes conservan la clasificación histórica.

`IncidentStatus` comienza en `PENDING`. La derivación inicial lo cambia a `ASSIGNED_TO_DEPARTMENT`. La ejecución y supervisión utilizan `WORK_ASSIGNED`, `IN_PROGRESS`, `RESOLVED` y `CLOSED`. La prioridad manual exige algún reporte validado. El interés propio se determina sobre todos los reportes del expediente, excluidos los rechazados. Cada decisión guarda nivel, justificación, fecha, actor y departamento responsable en ese instante.

La derivación y la transferencia conservan su historial en `DepartmentReferral`. Cada `Assignment` conserva el destinatario histórico de cada trabajo, su aceptación y su finalización. Una clave foránea compuesta comprueba el equipo o episodio técnico y su departamento. Un índice único parcial permite un solo trabajo abierto por expediente. La transición de estado puede referenciar únicamente trabajos del propio expediente. La aceptación de un equipo vincula al trabajo y conserva su primer actor aunque salga del equipo. Cualquier miembro elegible puede iniciar y resolver. Una sustitución termina la fila anterior y crea otra sin aceptación. Solo se guarda una transición si cambia el estado. La primera distribución congela la prioridad y el departamento incluso después de retirar o reabrir.

La resolución finaliza el trabajo y establece `resolvedAt`. Los reportes tardíos pueden revisarse hasta el cierre. La reapertura limpia la fecha vigente y conserva todas las resoluciones en el historial. El cierre exige revisión completa y un supervisor distinto del último resolutor. La desactivación de cuenta invalida sus tokens y retira los trabajos que quedarían sin ejecutor. Reactivar conserva los episodios abiertos, sin recuperar asignaciones terminadas.

La autorización para consultar coordenadas cartográficas es independiente del acceso al expediente completo.

### 3.4. Territorio y contexto urbano

El catálogo pertenece a la base de [contexto urbano](adr/ADR-020-contexto-urbano-microservicio.md). La V1 municipal conserva PostGIS y dos índices GiST para buscar duplicados con las coordenadas de incidencias y reportes. Mapas mantiene sus funciones nativas. La [transición](../urban-context-service/README.md#transición-del-catálogo) requiere una base municipal vacía.

[ER04](diagrams/relacional-04-contexto.mmd) separa las tablas de contexto y las propuestas futuras. En su propia base PostgreSQL 18/PostGIS 3.6, `urban_context.datasets` registra proveedor, licencia, versión, recuento y fechas. `features` conserva identidad numérica, clave externa por conjunto y recurso, CRS original, geometría reproyectada, atributos depurados y vigencia. Los índices GiST y de origen cubren las filas vigentes. `ingestion_runs` registra incluso fallos antes de publicar un conjunto. `stations` coordina las sincronizaciones y `observations` identifica medidas por estación e instante UTC.

El [catálogo](api/README.md#activos-urbanos) devuelve WKT en SRID 25830, admite detalle, cursor por ID, origen y categoría, o selección por `ST_DWithin` y `ST_Distance` de hasta 500 resultados. Los barrios y distritos son geometrías del catálogo. La resolución de áreas no añade columnas al expediente. Las pruebas [HTTP y PostGIS](../urban-context-service/tests/) sustituyen la cobertura histórica de UrbanAssetControllerIT. [DD-004](design-docs/DD-004-territorio.md) · [DD-005](design-docs/DD-005-contexto-urbano.md).

`UrbanAssetAssociation`, `ExternalSource` y `ExternalObservation` siguen siendo conceptos para vincular fuentes y activos a incidencias o zonas. `UrbanContextViewDTO` es una **vista** de diseño. No requiere una tabla del mismo nombre. Quedan la asociación al expediente, sus candidatos y el contexto agregado por incidencia. IA, clasificación, predicción, hotspots y RAG siguen siendo mejoras futuras. [RF21–RF24](pending.md#trazabilidad-de-requisitos).

## 4. Invitaciones y concesión de permisos

`StaffInvitation` tiene UUIDv7, `codeHash` como `byte[]` de **32 bytes** con unicidad SQL, `email` normalizado obligatorio (máximo 254; **no** FK a destinatario), rol obligatorio, departamento obligatorio para roles departamentales y ausente para globales, emisor `createdBy`, actores opcionales de canje/revocación y sus instantes emparejados, `createdAt`/`expiresAt` obligatorios. No hay columna persistida `status`: `ACTIVE`, `REDEEMED`, `REVOKED` y `EXPIRED` se derivan de las fechas (`statusAt`). Las restricciones comprueban ámbito, exclusión entre revocación/canje, pares fecha/actor, fechas válidas y `expiresAt` exclusivo.

`Department` posee UUIDv7, nombre de 2–120, código ASCII de 2–20 normalizado a mayúsculas, descripción opcional hasta 500, estado y fechas internas `createdAt`/`updatedAt`. Nombre y código son únicos sin distinguir mayúsculas. PostgreSQL 18 proporciona `uuidv7()` como default para inserciones SQL; JPA genera su UUID y mantiene las fechas. Se revalida que esté activo al emitir o canjear una invitación departamental. Flyway crea el catálogo vacío y el seed de desarrollo aporta ejemplos; se administran mediante GET/POST/PATCH, sin DELETE. [contrato de Departamentos](api/README.md#catálogos-municipales). `DepartmentMembership` contiene UUIDv7, usuario, departamento, rol departamental, `joinedAt`, `leftAt` opcional, `CHECK` temporal y un índice único parcial sobre `(user_id, department_id, role_code) WHERE left_at IS NULL`; conserva la historia con alta por canje, [terminación y reingreso](adr/ADR-013-pertenencias-usuarios-departamentos.md).

Al canjear una invitación a `AUDITOR` se incorpora el rol a `user_roles` y se registra su concesión junto con el canje en `audit_outbox`. El canje departamental abre un episodio nuevo. Se comprueba `[createdAt, expiresAt)` tras adquirir los bloqueos y también para el instante efectivo, posterior al fin del episodio anterior y a los hitos de los padres. Una violación revierte el conjunto.

El [catálogo de acontecimientos](events/producers.md) especifica los datos de las invitaciones. El sobre omite el código, HMAC, correo del invitado y JWT. El consumidor almacena el UUID de actor sin FK remota. La publicación y el consumo pueden diferirse y repetirse.

Las FK históricas usan `ON DELETE RESTRICT`; la limpieza de cuentas **no verificadas** conserva cualquier usuario con referencias históricas, sin bloquear el barrido de cuentas eliminables. `StaffInvitation.email` sin FK permite que una cuenta pendiente se elimine tras 24 horas y que su futuro titular vuelva a registrarse y canjear, si el código sigue vigente. Emisión no crea `User`; canje, concesión y Outbox comparten una única transacción con bloqueo de organización y orden **usuario → invitación → departamento**, protección ante duplicados y conservación de `CITIZEN`. [ADR-007: reglas de concesión](adr/ADR-007-invitaciones-personal.md) y [Desarrollo: pruebas](development.md).

## 5. Identificadores, tipos y invariantes

Category pertenece al módulo `categories`; Department y DepartmentMembership pertenecen a `organization`. Son catálogos distintos y solo Department tiene código y fechas internas.

La política general es **UUIDv7** generados en Hibernate para identidades de entidad persistida, con excepciones deliberadas de claves compuestas/naturales (`UserRoleId`, `RoleCode`) y claves externas de proveedores que pueden ser cadenas. Las relaciones se expresan con FK y nulabilidad reales en V1; las representaciones OpenAPI usan `format: uuid` cuando corresponde, sin garantizar la versión específica de UUID por el esquema. Las fechas UTC representan instantes. Los DTO omiten información sensible y no son copias de entidades.

Los seis códigos de rol son `CITIZEN`, `OPERATOR`, `ADMIN`, `AUDITOR`, `TECHNICIAN` y `DEPARTMENT_COORDINATOR`. `RoleCode` determina ámbito global/departamental; no existe `RoleScope` persistido. Los permisos departamentales se consultarán siempre en el contexto del recurso. Un estado dibujado de incidencia **no** es una transición programada ni autoriza acciones por sí mismo.

La reasociación modifica la FK del reporte y su fecha de incorporación en una transacción. `REPORT_REASSOCIATED` conserva origen y destino aunque se elimine el origen provisional. El archivo depende del historial de dominio local. El registro de transporte `audit_outbox` no tiene FK a recursos eliminables; su UUID identifica el acontecimiento y `requestId` agrupa los efectos de una misma operación. [Matriz de productores](events/producers.md).

## 6. Revisión obligatoria del dominio con cada tag OpenAPI

1. Identificar casos de uso, requisitos, operaciones, roles, resultados y límites de alcance.
2. Revisar simultáneamente `docs/api/backend/paths/<tag>.yaml`, los esquemas de `components/`, ER, catálogo de clases y ADR asociados.
3. Resolver discrepancias de PK/FK, nulabilidad, asociaciones, valores permitidos, estados, reglas de autorización y DTO **antes de implementar**.
4. Actualizar las fuentes Mermaid, textos, ADR, OpenAPI modular y pruebas. Generar los SVG en local para revisar las vistas afectadas. Validar el contrato con `./scripts/openapi.ps1 -Validate`.
5. Implementar **solo** las entidades/servicios/endpoints necesarios en el tag elegido, con migraciones nuevas y tests apropiados. Una ruta descrita en OpenAPI no demuestra que exista en Java.

## Referencias entre modelo y contrato

El modelo lógico distingue derivación a un departamento de asignación de trabajo a un equipo o técnico. Las restricciones de aceptación, exclusividad y finalización se trazan en [ADR-010](adr/ADR-010-ciclo-vida-y-asignaciones.md). En la API, un DTO de lectura puede agregar entidades, omitir actores o reservar un campo opcional para una fase posterior. La presencia de un tipo en OpenAPI no crea una tabla ni concede autorización. [Contrato HTTP](api/README.md) · [Registro de pendientes](pending.md).

Un comentario pertenece al expediente y conserva autor, texto, visibilidad e instante. Si se traslada su único reporte, el expediente de origen se archiva para conservar el comentario. Una evidencia técnica pertenece a la asignación histórica y conserva su autor y los datos de baja lógica. Cada asignación admite hasta cinco fotos activas, con un límite independiente del aplicado a cada reporte ciudadano. La resolución puede registrarse aunque no se haya aportado una fotografía.

## Proyección del panel municipal

`Incident` aporta una fila por expediente sin `merged_into_id`, aunque se hayan agrupado varios reportes. La categoría, el departamento, la prioridad y el estado son los actuales. La fecha de creación determina la cohorte. La primera transición válida hacia `RESOLVED` se obtiene del historial municipal incluso tras reabrir. El instante `resolved_at` de la resolución vigente puede estar vacío entonces. Las relaciones de coordinación y la vista `active_work_technicians` solo comprueban existencia, sin multiplicar filas. Un punto visible por titularidad o publicación en el mapa ordinario no basta para incluirlo en esta proyección.

`StatisticsDTO` es una lectura agregada sin tabla ni identidad persistente. El cálculo no escribe eventos. [DD-007](design-docs/DD-007-dashboard-municipal.md#indicadores) define unidades, ausencias y cohorte. [ADR-022](adr/ADR-022-analitica-operativa.md) distingue caché de estado persistente. La pertenencia territorial del expediente sigue pendiente.
