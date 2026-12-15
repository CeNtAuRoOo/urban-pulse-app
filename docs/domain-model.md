# Modelo de dominio UrbanPulse: diseño v1 y módulos implementados

> La migración inicial V1 contiene 23 tablas de dominio en `public` y una en `cartografia`, sin contar las de extensiones, Flyway o desarrollo. Incluye PostGIS y las funciones del mapa provincial. V2 añade audit_outbox, V3 incorpora AUDITOR y V4 retira audit_events del dominio. La [matriz de requisitos](pending.md#trazabilidad-de-requisitos) recoge la cobertura de RF01–RF26.

## Ciclo de la incidencia

1. **Registro y seguimiento.** El informante crea un [reporte geolocalizado](design-docs/DD-002-expediente.md) que abre una incidencia operativa. Puede adjuntar [fotografías privadas](design-docs/DD-008-almacenamiento-imagenes.md), consultar sus reportes y el historial y corregirlos mientras su estado lo permita. Identidad y los catálogos determinan los permisos y la clasificación disponible.
2. **Revisión municipal.** El personal justifica sus decisiones, puede pedir información al informante y fija la prioridad manual. La reasociación conserva cada reporte y su identidad. La derivación incorpora el expediente a la bandeja del departamento responsable.
3. **Trabajo y supervisión.** El departamento administra sus equipos y adscripciones históricas. Asigna el trabajo a un técnico o equipo, que puede aceptarlo, iniciarlo y resolverlo. La supervisión permite reabrir o cerrar la incidencia resuelta. El expediente conserva los destinatarios y el historial de cada asignación.
4. **Contexto y seguimiento transversal.** El mapa provincial muestra la información autorizada y el catálogo urbano admite búsquedas independientes. El alta funciona aunque no estén disponibles los proveedores externos. Las fuentes, las notificaciones, los indicadores y la asistencia requieren [contratos y datos propios](pending.md#funcionalidad).

## 1. Fuentes y criterio de interpretación

El dominio de UrbanPulse parte del [enunciado](../README.md), los [ADR](adr/README.md), el [diseño OpenAPI modular](api/README.md), las entidades JPA realmente presentes y sus migraciones SQL. El contrato actual de la API es `0.10.0`; `0.2.0` fue una versión inicial de diseño, no la versión vigente. Los modelos se mantienen de forma incremental, con un alcance deliberadamente reducido en cada tag.

Una **entidad de dominio** expresa identidad y reglas de negocio; una **entidad JPA** representa persistencia efectivamente implementada y un **DTO** representa datos intercambiables de la API. No se deben confundir. Una clase puede figurar en el diagrama sin código Java ni tabla; el YAML puede definir rutas de diseño que todavía no responden en la aplicación.

## 2. Los diagramas y sus funciones

- [Modelo relacional, cinco páginas](diagrams/relacional.drawio): **ER01** Incidencias, **ER02** tramitación y auditoría, **ER03** identidad, invitaciones, departamentos y organización, **ER04** territorio/contexto; **ER05** detalle de Tramitación integrado en V1. Las exportaciones [`relacional-01.svg`](diagrams/images/relacional-01.svg) a [`relacional-05.svg`](diagrams/images/relacional-05.svg) se encuentran en el mismo directorio.
- [Catálogo de clases simplificadas](diagrams/clases-simplificado.drawio): una página de clases, enums, embebidos y DTO, **sin líneas de relación UML por decisión de diseño**. Relaciones y claves se estudian en el ER; [SVG exportado](diagrams/images/clases-simplificado.svg).
- [C4 contexto y contenedores](diagrams/README.md): arquitectura exterior y almacenamiento. Reflejan correo SMTP/Mailpit y solo fotografías en el alcance inicial.

Las fuentes editables distinguen la V1 consolidada y las entidades conceptuales. El [inventario](diagrams/README.md) relaciona cada página editable con su exportación manual y describe la comprobación visual. [Seguimiento gráfico O04](pending.md#o04).

## 3. Conceptos principales y estado

### 3.1. Reporte ciudadano e incidencia operativa

Cada alta crea `Report` e `Incident` con UUIDv7 distintos. El reporte pertenece a un único expediente y conserva su informante, texto, coordenadas, revisión y fotografías. `associatedAt` identifica el comienzo de su asociación vigente. El expediente conserva la posición operativa tomada en el alta, la categoría común, la prioridad y el departamento responsable. La corrección de coordenadas individuales mantiene la posición del expediente.

Un expediente operativo tiene al menos un reporte. Puede continuar en `PENDING` con todos rechazados. La fila reservada para un origen absorbido estará vacía, con `mergedInto` apuntando al destino. Los listados y mapas excluyen esas filas.

Report e Incident conservan sus propias fechas y versiones. Una corrección individual efectiva avanza Report.updatedAt y Report.version. Una reclasificación aislada avanza únicamente Incident, aunque modifica la proyección y la ETag del reporte. La reasociación fija associatedAt, que las correcciones posteriores conservan.

#### Catálogo Category

Su finalidad es clasificar incidencias y contiene únicamente `id` UUIDv7 de Hibernate, `name`, `description` nullable y `active`. V1 crea `categories` sin semillas; V1 incluye la FK opcional desde Incident. No tiene `code`, `createdAt` ni `updatedAt`: las fechas no son necesarias para las operaciones contratadas ni sustituyen la [cobertura parcial de RF18](pending.md#f10).

El nombre se normaliza con `trim()`, conserva espacios interiores y admite 2–100 puntos de código Unicode; no puede estar en blanco. La descripción, sin recortar, admite hasta 500. `CodePointLength` cuenta puntos de código, en lugar de unidades UTF-16, para coincidir con PostgreSQL y OpenAPI. V1 usa `name VARCHAR(100) NOT NULL`, `description VARCHAR(500)` nullable y `active BOOLEAN NOT NULL DEFAULT true`; sus restricciones también exigen nombre recortado y no blanco en inserciones SQL externas. El índice único `lower(name)` incluye filas inactivas. Las comprobaciones preventivas del repositorio usan el mismo `lower`, evitando diferencias de conversión de mayúsculas. No se normalizan acentos ni formas Unicode equivalentes.

La creación admite descripción ausente y activa la categoría por defecto. Desactivación y reactivación conservan UUID y nombre reservado; no hay borrado. Mantener el propio nombre o cambiar solo sus mayúsculas no produce conflicto consigo misma. El [contrato HTTP](api/README.md#contrato-de-categorías) define omisión/null, actualización parcial y orden del listado; la unicidad en PostgreSQL también se aplica a las escrituras concurrentes.

La relación implementada es **Category 0..N Incident; cada Incident tiene 0..1 Category**. Una categoría recibida debe existir y estar activa; su desactivación posterior conserva las referencias históricas. Los [diagramas ER01 y de clases](diagrams/README.md) recogen nulabilidad y restricciones de Category; la integración con incidencias utiliza la entidad y el catálogo existentes.

### 3.2. Identidad, roles y organización — parcialmente implementado

| Concepto                       | Regla o responsabilidad                                                                                                                   | Estado                                              |
| ------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
| `User`                         | Una cuenta por email normalizado; rol base `CITIZEN`, `emailVerified=false` al registrarse, `tokenVersion` y preferencias de notificación | JPA y V1 implementados                              |
| `Role`, `RoleCode`, `UserRole` | `CITIZEN`, `OPERATOR` y `ADMIN` globales; código de rol persistido y asociación compuesta, sin `Role.scope`                               | JPA y V1 implementados                              |
| `EmailVerification`            | Código de ocho dígitos protegido por HMAC, caducidad, intentos y limpieza de cuentas pendientes                                           | JPA y V1 implementados                              |
| `StaffInvitation`              | Autorización temporal ligada a email para obtener un rol; no concede permisos antes del canje                                             | JPA y V1 implementados                              |
| `Department`                   | Nombre y código únicos, descripción, estado y fechas                                                                                      | JPA, V1 y administración implementados; sin DELETE  |
| `DepartmentMembership`         | Permiso departamental `TECHNICIAN` o `DEPARTMENT_COORDINATOR`, con inicio, fin opcional e historial                                       | Alta interna y retirada administrativa por episodio |
| `Team`/`TeamMembership`        | Equipos estables e historial de pertenencias/adscripciones                                                                                | Catálogo y adscripciones históricas en V1           |
| `AuditEvent`                   | Evento administrativo con actor, recurso, instante, detalles y correlación opcional                                                       | JPA y V1, sin endpoint público                      |

**Ámbitos y autorización:** `OPERATOR` actúa transversalmente en operaciones globales de revisión y prioridad; `ADMIN` es global. `AUDITOR` habilita las consultas generales de auditoría sin dar acceso al expediente. La coordinación vigente de un departamento activo permite leer sus expedientes y reportes validados. Una pertenencia técnica por sí sola no concede estas operaciones. Un usuario puede conservar `CITIZEN` y sumar permisos. Los roles globales vigentes se leen desde PostgreSQL en cada petición con JWT, que por sí solo **no** incorpora los permisos como fuente de verdad.

Un equipo conserva su departamento, incluso cuando se desactiva. La unicidad del código y del nombre comprende los equipos inactivos del mismo departamento. La desactivación conserva las adscripciones abiertas. Al reactivar, cada consulta recalcula la elegibilidad con la cuenta activa y verificada, el rol base, el episodio técnico vigente y el estado del departamento. Un equipo vacío puede figurar en el catálogo.

La coordinación puede finalizar una adscripción al equipo. Solo ADMIN puede revocar el permiso departamental. La revocación registra al responsable y cierra en el mismo instante todas las adscripciones abiertas de ese episodio. Una asignación individual activa o un equipo con trabajo que se quedaría sin técnicos elegibles impiden la operación completa. Otro episodio del mismo titular conserva sus permisos. Un nuevo ingreso requiere nuevas adscripciones.

Las consultas paginadas aplican los filtros antes del límite y del total en una transacción de lectura repetible. ADMIN y OPERATOR consultan el catálogo histórico. La coordinación lo consulta y administra dentro de su departamento activo. En un departamento inactivo solo se admite la retirada administrativa del permiso.

### 3.3. Tramitación — revisión, distribución y ejecución

`ReportStatus` admite `REPORTED`, `AWAITING_INFORMATION`, `VALIDATED` y `REJECTED`. El personal global puede revisar reportes ajenos. Cada solicitud solo admite una respuesta de su informante. La primera validación confirma una categoría activa. Las siguientes conservan la clasificación histórica.

`IncidentStatus` comienza en `PENDING`. La derivación inicial lo cambia a `ASSIGNED_TO_DEPARTMENT`. La ejecución y supervisión utilizan `WORK_ASSIGNED`, `IN_PROGRESS`, `RESOLVED` y `CLOSED`. La prioridad manual exige algún reporte validado. El interés propio se determina sobre todos los reportes del expediente, excluidos los rechazados. Cada decisión guarda nivel, justificación, fecha, actor y departamento responsable en ese instante.

La derivación y la transferencia conservan su historial en `DepartmentReferral`. Cada `Assignment` conserva el destinatario histórico de cada trabajo, su aceptación y su finalización. Una clave foránea compuesta comprueba el equipo o episodio técnico y su departamento. Un índice único parcial permite un solo trabajo abierto por expediente. La transición de estado puede referenciar únicamente trabajos del propio expediente. La aceptación de un equipo vincula al trabajo y conserva su primer actor aunque salga del equipo. Cualquier miembro elegible puede iniciar y resolver. Una sustitución termina la fila anterior y crea otra sin aceptación. Solo se guarda una transición si cambia el estado. La primera distribución congela la prioridad y el departamento incluso después de retirar o reabrir.

La resolución finaliza el trabajo y establece `resolvedAt`. Los reportes tardíos pueden revisarse hasta el cierre. La reapertura limpia la fecha vigente y conserva todas las resoluciones en el historial. El cierre exige revisión completa y un supervisor distinto del último resolutor. La desactivación de cuenta invalida sus tokens y retira los trabajos que quedarían sin ejecutor. Reactivar conserva los episodios abiertos, sin recuperar asignaciones terminadas.

La autorización para consultar coordenadas cartográficas es independiente del acceso al expediente completo.

### 3.4. Territorio y contexto urbano — persistencia parcial

La migración `V1__initial_schema.sql` habilita PostGIS, crea el esquema `cartografia`, la tabla `contexto_urbano` y sus índices GiST/B-tree. `UrbanAsset` es una entidad JPA implementada que representa filas de esa tabla. El módulo `urban_context` dispone de `GET /api/v1/urban-assets`, búsqueda opcional por `source_table` y búsqueda por proximidad con `ST_DWithin`/`ST_Distance`; la geometría se serializa como WKT en SRID 25830. Véase [PostGIS y contexto urbano](design-docs/DD-004-territorio.md).

Esta implementación es un catálogo unificado que se instala vacío: no es todavía una integración con proveedores. `UrbanAssetAssociation`, `ExternalSource`, `ExternalObservation` y `UrbanContextViewDTO` continúan siendo conceptos de diseño para vincular activos, fuentes y datos contextuales con incidencias o zonas. `UrbanContextViewDTO` es una **vista**, no una tabla. No hay endpoints implementados de asociación, observaciones externas ni contexto agregado por incidencia. Los ámbitos IA, clasificación, predicción, hotspots y RAG siguen siendo mejoras futuras.

Compose y Testcontainers utilizan PostgreSQL 18 con PostGIS 3.6. La suite `UrbanAssetControllerIT` recorre HTTP, seguridad, Hibernate Spatial y la tabla calificada en `cartografia` con datos sintéticos.

## 4. Modelo implementado de Invitaciones (Flyway V1)

`StaffInvitation` tiene UUIDv7, `codeHash` como `byte[]` de **32 bytes** con unicidad SQL, `email` normalizado obligatorio (máximo 254; **no** FK a destinatario), rol obligatorio, departamento obligatorio para roles departamentales y ausente para globales, emisor `createdBy`, actores opcionales de canje/revocación y sus instantes emparejados, `createdAt`/`expiresAt` obligatorios. No hay columna persistida `status`: `ACTIVE`, `REDEEMED`, `REVOKED` y `EXPIRED` se derivan de las fechas (`statusAt`). Las restricciones comprueban ámbito, exclusión entre revocación/canje, pares fecha/actor, fechas válidas y `expiresAt` exclusivo.

`Department` posee UUIDv7, nombre de 2–120, código ASCII de 2–20 normalizado a mayúsculas, descripción opcional hasta 500, estado y fechas internas `createdAt`/`updatedAt`. Nombre y código son únicos sin distinguir mayúsculas. PostgreSQL 18 proporciona `uuidv7()` como default para inserciones SQL; JPA genera su UUID y mantiene las fechas. Se revalida que esté activo al emitir o canjear una invitación departamental. Flyway crea el catálogo vacío y el seed de desarrollo aporta ejemplos; se administran mediante GET/POST/PATCH, sin DELETE. [contrato de Departamentos](api/README.md#departamentos-implementados-catálogos). `DepartmentMembership` contiene UUIDv7, usuario, departamento, rol departamental, `joinedAt`, `leftAt` opcional, `CHECK` temporal y un índice único parcial sobre `(user_id, department_id, role_code) WHERE left_at IS NULL`; conserva la historia con baja y reingreso internos; sin API de retirada.

`AuditEvent` contiene UUIDv7, `actor` opcional, `action`/`resourceType` hasta 80, `resourceId` hasta 128, `summary` opcional hasta 500, `details` JSONB obligatorio, `requestId` opcional hasta 128 y `occurredAt`. Los eventos de Invitaciones guardan solo rol, ámbito y `departmentId` si corresponde, nunca código, HMAC, correo del invitado ni JWT. El recurso histórico es una referencia lógica, no una FK polimórfica.

Las FK históricas usan `ON DELETE RESTRICT`; la limpieza de cuentas **no verificadas** conserva cualquier usuario con referencias históricas, sin bloquear el barrido de cuentas eliminables. `StaffInvitation.email` sin FK permite que una cuenta pendiente se elimine tras 24 horas y que su futuro titular vuelva a registrarse y canjear, si el código sigue vigente. Emisión no crea `User`; canje, concesión y auditoría comparten una única transacción con bloqueos **usuario → invitación → departamento**, protección ante duplicados y conservación de `CITIZEN`. [ADR-007: reglas de concesión](adr/ADR-007-invitaciones-personal.md) y [Desarrollo: pruebas](development.md).

## 5. Identificadores, tipos y invariantes

Category pertenece al módulo `categories`; Department y DepartmentMembership pertenecen a `organization`. Son catálogos distintos y solo Department tiene código y fechas internas.

La política general es **UUIDv7** generados en Hibernate para identidades de entidad persistida, con excepciones deliberadas de claves compuestas/naturales (`UserRoleId`, `RoleCode`) y claves externas de proveedores que pueden ser cadenas. Las relaciones se expresan con FK y nulabilidad reales en V1; las representaciones OpenAPI usan `format: uuid` cuando corresponde, sin garantizar la versión específica de UUID por el esquema. Las fechas UTC representan instantes. Los DTO omiten información sensible y no son copias de entidades.

Los seis códigos de rol son `CITIZEN`, `OPERATOR`, `ADMIN`, `AUDITOR`, `TECHNICIAN` y `DEPARTMENT_COORDINATOR`. `RoleCode` determina ámbito global/departamental; no existe `RoleScope` persistido. Los permisos departamentales se consultarán siempre en el contexto del recurso. Un estado dibujado de incidencia **no** es una transición programada ni autoriza acciones por sí mismo.

La reasociación modifica la FK del reporte y su fecha de incorporación en una transacción. `REPORT_REASSOCIATED` conserva origen y destino aunque se elimine el origen provisional. El archivo depende del historial de dominio local. El registro de transporte `audit_outbox` no tiene FK a recursos eliminables; su UUID identifica el acontecimiento y `requestId` agrupa los efectos de una misma operación. [Matriz de productores](../audit-service/docs/integration-coverage.md).

## 6. Revisión obligatoria del dominio con cada tag OpenAPI

1. Identificar casos de uso, requisitos, operaciones, roles, resultados y límites de alcance.
2. Revisar simultáneamente `docs/api/openapi/paths/<tag>.yaml`, los esquemas de `components/`, ER, catálogo de clases y ADR asociados.
3. Resolver discrepancias de PK/FK, nulabilidad, asociaciones, valores permitidos, estados, reglas de autorización y DTO **antes de implementar**.
4. Actualizar fuentes `.drawio`, textos, ADR, OpenAPI modular y pruebas; dejar las exportaciones SVG a regeneración manual del responsable en el mismo cambio cuando evolucionen las entidades compartidas. No editar los archivos de salida `api/openapi.yaml` y `api/openapi.html` directamente; regenerarlos con Redocly.
5. Implementar **solo** las entidades/servicios/endpoints necesarios en el tag elegido, con migraciones nuevas y tests apropiados. Una ruta descrita en OpenAPI no demuestra que exista en Java.

## Referencias entre modelo y contrato

El modelo lógico distingue derivación a un departamento de asignación de trabajo a un equipo o técnico. Las restricciones de aceptación, exclusividad y finalización se trazan en [ADR-010](adr/ADR-010-ciclo-vida-y-asignaciones.md). En la API, un DTO de lectura puede agregar entidades, omitir actores o reservar un campo opcional para una fase posterior. La presencia de un tipo en OpenAPI no crea una tabla ni concede autorización. [Contrato HTTP](api/README.md) · [Registro de pendientes](pending.md).

Un comentario pertenece al expediente y conserva autor, texto, visibilidad e instante. Si se traslada su único reporte, el expediente de origen se archiva para conservar el comentario. Una evidencia técnica pertenece a la asignación histórica y conserva su autor y los datos de baja lógica. Cada asignación admite hasta cinco fotos activas, con un límite independiente del aplicado a cada reporte ciudadano. La resolución puede registrarse aunque no se haya aportado una fotografía.
