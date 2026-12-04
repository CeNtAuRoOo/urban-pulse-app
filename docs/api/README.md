# Documentación de la API REST UrbanPulse

> El contrato OpenAPI publica las operaciones disponibles bajo `/api/v1`. Los fragmentos de diseño de informes y contexto agregado se conservan en el repositorio para las etapas posteriores.

## Contratos de auditoría

El [servicio de auditoría](audit-service/openapi.yaml) publica cuatro GET en 8081. Los tres GET del [adaptador interno](audit-internal/openapi.yaml) usan el puerto 8080. El servicio envía `X-UrbanPulse-Service-Key` y, salvo en la sonda de salud, el Bearer original. El backend reconoce a ADMIN para la consulta general. El rol AUDITOR queda pendiente en identidad. El acceso contextual del técnico se limita a los reportes validados del trabajo vigente.

Estos contratos se validan por separado de las 83 operaciones públicas. La primera entrega recibe mensajes sintéticos. El historial de 8080 sigue leyendo los hechos locales y conserva las transiciones de trabajo que la proyección externa aún no incluye.

```sh
node tools/openapi/node_modules/@redocly/cli/bin/cli.js lint docs/api/audit-service/openapi.yaml docs/api/audit-internal/openapi.yaml
```

## Duplicados y derivación

Desde la versión 0.9.0 están disponibles las sugerencias de duplicados, el traslado de un reporte, la bandeja departamental, la asignación de departamento y las dos lecturas de su historial. El PUT de reasociación incluye el UUID del origen observado y las versiones del reporte, del origen y del destino. Las escrituras de reasociación y derivación rechazan JSON mal formado con 400 y propiedades desconocidas con 422 UNKNOWN_PROPERTY. En la derivación inicial puede elegirse una categoría activa. La transferencia conserva la categoría y la prioridad existentes.

Los clientes que actúan por coordinación deben admitir la ausencia de reportCount y reporter, y el valor null en uploadedBy y respondedBy de reportes validados ajenos. Los estados y totales departamentales se filtran en el servidor. [Operaciones y ejemplos](openapi/paths/derivacion.yaml) · [Decisiones del dominio](../design-docs/DD-002-expediente.md).

Las rutas municipales de equipos, adscripciones y técnicos devuelven 400 por JSON desconocido, duplicado o de tipo incorrecto. Las altas y ediciones con datos de catálogo inválidos devuelven 422. La bandeja técnica y la historia de trabajo se consultan por separado. [Organización municipal](openapi/paths/organizacion.yaml).

El contrato 0.10.0 reúne 61 rutas y 83 operaciones implementadas en nueve etiquetas bajo `/api/v1`. Otras 28 operaciones de diseño quedan fuera del bundle. Corresponden a administración (4), analítica (4), asistencia (4), conocimiento (3), contexto urbano (5), informes (4) y notificaciones (4). Los roles departamentales de `x-roles` se comprueban en la base de datos para cada recurso.

## Fuente de verdad y artefactos derivados

La [batería k6](../../k6/README.md) incluye escenarios del contrato anterior a la separación entre Report e Incident.

| Ruta                                                                     | Función                                                                                                                                                   | Edición                        |
| ------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------ |
| [`openapi/base-openapi.yaml`](openapi/base-openapi.yaml)                 | Entrada principal de la especificación modular, metadatos, servidores y tags                                                                              | **Fuente editable**            |
| [`openapi/paths/`](openapi/paths/)                                       | Recursos y métodos por tag, entre ellos [`invitaciones.yaml`](openapi/paths/invitaciones.yaml) y [`autenticacion.yaml`](openapi/paths/autenticacion.yaml) | **Fuente editable**            |
| [`openapi/components/schemas/`](openapi/components/schemas/)             | DTO y esquemas de dominio y comunes                                                                                                                       | **Fuente editable**            |
| [`openapi/components/responses.yaml`](openapi/components/responses.yaml) | Respuestas de error/éxito compartidas                                                                                                                     | **Fuente editable**            |
| [`openapi.yaml`](openapi.yaml)                                           | Bundle monolítico con los `$ref` resueltos                                                                                                                | **Generado**: no editar a mano |
| [`openapi.html`](openapi.html)                                           | Documentación HTML renderizada                                                                                                                            | **Generado**: no editar a mano |

El servidor local del contrato es `http://localhost:8080/api/v1`, correspondiente al backend publicado por Compose.

La especificación usa OpenAPI 3.0.3, `application/json` y errores `ProblemDetail`. Los identificadores internos públicos apropiados se expresan como UUID; los IDs externos pueden ser cadenas. Los esquemas DTO **no** replican las tablas JPA y pueden tener campos opcionales omitidos (no equivale a `null`). `x-roles` explica la autorización prevista, pero el servidor aplica reglas reales y contextuales.

## Convenciones y reglas generales

- Rutas bajo `/api/v1`, sustantivos de recursos y operaciones HTTP explícitas; las acciones de dominio (revocación/canje) se modelan como recursos de operación.
- Autenticación Bearer JWT HS256, 7200 segundos, correo verificado para rutas de negocio; las autoridades globales reales se consultan en PostgreSQL y los permisos departamentales requieren contexto.
- Validación de JSON y DTO estrictos; `400` en cuerpo/tipos no interpretables, `422` en datos interpretables inválidos, `401`/`403` según autenticación/autorización, `409` para conflicto, `429 Retry-After`, `503` para DB indisponible y `500` genérico para fallos inesperados. No exponer detalles internos.
- `Cache-Control: no-store` en respuestas de invitaciones/identidad que contienen información sensible; `Location` en `201` de emisión con enlace al GET individual.
- La paginación de Invitaciones es por **número de página**, no por cursor: `page` desde 1, `pageSize` por defecto 20/máximo 100, filtros SQL, `PageMetadata`, orden `createdAt DESC, id DESC`.
- Los contratos de módulos todavía no implementados pueden contener requisitos revisables; no construir código por el mero hecho de que exista un `$ref`.

## Endpoints de Autenticación implementados

| Método | Ruta bajo `/api/v1`                 | Estado y comportamiento                                                       |
| ------ | ----------------------------------- | ----------------------------------------------------------------------------- |
| `POST` | `/auth/register`                    | `201 TokenDTO`, crea `CITIZEN` y cuenta pendiente de confirmar correo         |
| `POST` | `/auth/login`                       | `200 TokenDTO`; credenciales incorrectas `401` genérico                       |
| `POST` | `/users/me/password-changes`        | `204`, revoca JWT anteriores incrementando `tokenVersion`                     |
| `POST` | `/auth/email-verifications/confirm` | `204`; código decimal de ocho dígitos protegido por HMAC                      |
| `POST` | `/auth/email-verifications/resend`  | `202` solicitud de entrega, `204` si ya verificado, `410` si expiró la cuenta |

En el registro el JWT inicial es de acceso limitado hasta confirmar el correo. `EMAIL_VERIFIED` se obtiene de PostgreSQL en cada petición; el mismo JWT funciona tras la confirmación sin cambiar su versión. La verificación usa código de hasta diez minutos, cuenta no verificada hasta 24 horas y correo por `AFTER_COMMIT` con Mailpit exclusivamente local. Cinco POST auth con cuerpos de máximo 16 KiB y cuotas específicas de registro/login/verificación. Véase [autenticación](../design-docs/DD-001-identidad.md).

## Endpoints de Invitaciones implementados

| Método | Ruta bajo `/api/v1`                             | Autorización                  | Respuesta                       |
| ------ | ----------------------------------------------- | ----------------------------- | ------------------------------- |
| `POST` | `/staff-invitations`                            | `ADMIN` activo y verificado   | `201 InvitationDTO`, `Location` |
| `GET`  | `/staff-invitations`                            | `ADMIN` activo y verificado   | `200 InvitationPageDTO`         |
| `GET`  | `/staff-invitations/{invitationId}`             | `ADMIN` activo y verificado   | `200 InvitationDTO`             |
| `POST` | `/staff-invitations/{invitationId}/revocations` | `ADMIN` activo y verificado   | `204`                           |
| `POST` | `/users/me/staff-invitation-redemptions`        | `CITIZEN` activo y verificado | `200 InvitationRedemptionDTO`   |

`InvitationRequest` es `oneOf`: `GlobalInvitationRequest` asigna `OPERATOR`/`ADMIN` **sin campo** `departmentId` (tampoco `null`), y `DepartmentInvitationRequest` requiere `TECHNICIAN`/`DEPARTMENT_COORDINATOR` con `departmentId` existente/activo. El cliente no escoge `expiresAt`. Se emite una invitación para un correo aunque no exista aún usuario; no crea identidad ni concede permisos hasta canje.

Las respuestas administrativas `201/200` incluyen `Cache-Control: no-store`; sus DTO omiten los campos opcionales no presentes. Los filtros del listado se evalúan en SQL por estado, correo normalizado, rol y departamento; la paginación empieza en `page=1`, tiene `pageSize=20` por defecto (máximo 100), orden `createdAt DESC, id DESC` y metadatos `PageMetadata`. El código aleatorio Base64URL de **256 bits/43 caracteres** se entrega solo por correo, nunca en un DTO administrativo o SQL en claro; se guarda HMAC-SHA256 independiente de los otros secretos y vence a los siete días por defecto. El canje exige JWT y correo verificado coincidente, conserva `CITIZEN` y roles previos, concede `UserRole` o `DepartmentMembership` atómicamente junto al consumo y auditoría. Si el mismo permiso está activo, devuelve `409` y no consume la invitación; si el código es inválido/usado/revocado/caducado/ajeno, responde `422 INVALID_INVITATION_CODE` genérico. Departamento no válido: `422 INVALID_DEPARTMENT`; revocación de invitación no activa: `409 INVITATION_NOT_ACTIVE`.

Canje: cuotas locales independientes **10/900 s por usuario** y **30/900 s por IP**. Los tres POST de Invitaciones protegen el tamaño de cuerpo (16 KiB), con revocación sin cuerpo. `201` de emisión confirma persistencia, **no recepción SMTP**: el listener entrega `AFTER_COMMIT` y no hay reintentos/outbox. Se eliminaron del contrato `/auth/staff-registrations`, `StaffRegistrationRequest` e `InvitationCreatedDTO`. `UserDTO` incluye siempre pertenencias activas e históricas en registro, login, perfil y administración; el canje mantiene su DTO mínimo propio. [ADR-007: reglas y limitaciones](../adr/ADR-007-invitaciones-personal.md) y [Desarrollo: pruebas](../development.md).

### Departamentos implementados (Catálogos)

La desactivación devuelve 409 `DEPARTMENT_HAS_OPEN_INCIDENTS` si el departamento conserva expedientes operativos asignados en un estado distinto de CLOSED.

| Método | Ruta bajo `/api/v1`           | Autorización              | Respuesta                                   |
| ------ | ----------------------------- | ------------------------- | ------------------------------------------- |
| GET    | `/departments`                | Correo verificado         | 200, activos/inactivos ordenados por nombre |
| GET    | `/departments/{departmentId}` | Correo verificado         | 200, unidad solicitada                      |
| POST   | `/departments`                | ADMIN y correo verificado | 201, DepartmentDTO y Location               |
| PATCH  | `/departments/{departmentId}` | ADMIN y correo verificado | 200, DepartmentDTO                          |

El DTO de respuesta contiene `id`, `name`, `code`, `description` y `active`. Las fechas quedan internas; no se exponen entidades JPA.

Nombre obligatorio de 2–120 puntos de código Unicode; código obligatorio de 2–20, exclusivamente letras ASCII, números, guion y guion bajo. Se aplica `trim()` de Java a nombre/código antes de validar; se conservan espacios interiores del nombre. El código se convierte a mayúsculas con Locale.ROOT. Nombre y código son únicos sin distinguir mayúsculas. Las restricciones de longitud del contrato se refieren a los valores normalizados. Descripción opcional de hasta 500 puntos de código Unicode, sin recortarla automáticamente. Alta con `active=true` cuando se omite o envía null.

En PATCH, omitir un campo conserva su valor; null explícito devuelve 400. Esto mantiene los campos PATCH no anulables del contrato. Una descripción vacía elimina su contenido, sin convertirlo a SQL NULL. Un objeto vacío, cadenas fuera de límites o códigos inválidos devuelven 422. `active=false` desactiva y conserva UUID e historial; no hay DELETE. Si los valores enviados son idénticos, Hibernate puede no emitir UPDATE ni cambiar updatedAt.

Los errores de ambos catálogos se describen en [Errores compartidos](#errores-compartidos-de-catálogos).

### Contrato de categorías

**Categorías:** `GET /api/v1/categories` y `GET /api/v1/categories/{categoryId}` devuelven 200 para usuarios verificados, incluidas categorías inactivas; listado completo por nombre ascendente según PostgreSQL y UUID como desempate. `POST` devuelve 201 con Location absoluta y `PATCH` devuelve 200; ambas requieren ADMIN global verificado. Se consultan los permisos actuales en BD.

`CategoryResponse` expone siempre `id`, `name`, `description` y `active`, sin `code`. En [el esquema OpenAPI](openapi/components/schemas/catalogos.yaml), `description` es una propiedad requerida y nullable: si no hay descripción, las cuatro operaciones devuelven explícitamente `"description": null`, sin omitir la clave. Este comportamiento está cubierto por `CategoryControllerTest`. Los límites y la normalización se mantienen en el [modelo de dominio](../domain-model.md#catálogo-category).

Creación: descripción omitida/null → null, active omitido/null → true; `false` se conserva. PATCH: omitir conserva, null explícito → 400, objeto vacío → 422, `description: ""` limpia sin convertir a null; active permite desactivar/reactivar sin borrar. Los DTO rechazan propiedades desconocidas, incluidas `code` o `roles`; los permisos provienen del usuario autenticado.

### Errores compartidos de catálogos

Los errores usan `application/problem+json` y el contrato común `ProblemDetail` (`code`, `title`, `status`, `detail`, `instance`):

| Estado | Código y condición                                                                                                                                                                                                   |
| ------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 400    | `INVALID_JSON`: JSON ilegible, tipos incorrectos, claves duplicadas, contenido sobrante o null explícito en PATCH; `INVALID_PARAMETER`: UUID mal formado.                                                            |
| 401    | `UNAUTHORIZED`: JWT ausente, inválido, caducado o revocado; incluye `WWW-Authenticate: Bearer`.                                                                                                                      |
| 403    | `EMAIL_NOT_VERIFIED` o `FORBIDDEN`, según verificación y permisos.                                                                                                                                                   |
| 404    | `CATEGORY_NOT_FOUND` o `DEPARTMENT_NOT_FOUND`, según recurso.                                                                                                                                                        |
| 409    | `CATEGORY_DUPLICATE`: nombre reservado por otra categoría; `DEPARTMENT_DUPLICATE`: nombre o código de otro departamento. `DEPARTMENT_HAS_OPEN_INCIDENTS`: desactivación impedida por expedientes abiertos asignados. |
| 422    | `VALIDATION_ERROR` o `UNKNOWN_PROPERTY`.                                                                                                                                                                             |
| 500    | `INTERNAL_ERROR`.                                                                                                                                                                                                    |
| 503    | `SERVICE_UNAVAILABLE`: indisponibilidad tipada de PostgreSQL.                                                                                                                                                        |

Los manejadores comunes no exponen SQL, restricciones internas, tokens ni secretos en las respuestas. La [arquitectura](../architecture.md#persistencia-y-operación) documenta la traducción selectiva de conflictos y la auditoría RF18 pendiente; la [guía de desarrollo](../development.md#verificación-del-backend), sus pruebas.

## Contexto urbano: búsqueda de activos implementada

`GET /api/v1/urban-assets` consulta la tabla PostGIS `cartografia.contexto_urbano`. Acepta `type` para filtrar por `source_table` y, opcionalmente, el grupo completo `latitude`, `longitude`, `radiusMeters` para una búsqueda espacial métrica. Los tres parámetros de proximidad deben aparecer juntos; latitud y longitud se reciben en WGS84 y el punto se transforma a EPSG:25830 antes de aplicar `ST_DWithin`. El radio permitido es 1–5.000 m; ambos modos limitan a 500 filas en base de datos. El listado se ordena por ID y la consulta espacial por distancia e ID. El DTO real contiene un ID numérico, metadatos de origen y `geom` como WKT (sin prefijo SRID; se interpreta como EPSG:25830).

No confundir este endpoint implementado con las rutas futuras de contexto agregado por incidencia, candidatos/asociaciones de activos o consultas de observaciones externas. El esquema conceptual `UrbanAssetDTO` del modelo objetivo no es el DTO real de este endpoint: OpenAPI usa `UrbanAssetRecordDTO` para la respuesta del catálogo. La política de privacidad, los límites del listado y los requisitos de instalación se documentan en [PostGIS y contexto urbano](../design-docs/DD-004-territorio.md).

## Usuarios implementados

| Método      | Ruta              | Permiso                          |
| ----------- | ----------------- | -------------------------------- |
| GET / PATCH | `/users/me`       | Titular activo y verificado      |
| GET         | `/users`          | ADMIN global activo y verificado |
| GET / PATCH | `/users/{userId}` | ADMIN global activo y verificado |

Son cinco operaciones. PATCH propio solo admite `displayName`, con 2–120 puntos Unicode después de recortar espacios y controles de borde; rechaza controles interiores, null, PATCH vacío y propiedades adicionales. OpenAPI documenta los límites normalizados con extensiones `x-normalized-*`, sin imponer un máximo sobre el texto bruto que impediría recortar sus espacios. PATCH administrativo solo admite `active`: `409 LAST_ACTIVE_ADMIN` protege al último administrador activo y verificado, incluida la propia cuenta; autodesactivarse es posible si queda otro.

El listado usa `page=1`, `pageSize=20` (1–100), offset máximo `2147483647` y orden `createdAt DESC, id ASC`. Filtra `role` global o departamental activo y `active`, con totales en `shared.pagination.PageMetadata`. UUID/enums/parámetros incorrectos producen 400, datos inválidos 422, usuario ausente 404 NOT_FOUND; faltas de identidad/permisos 401/403 y fallos internos/disponibilidad 500/503 saneados. Las respuestas protegidas incluyen `Cache-Control` con `no-store`.

`UserDTO` siempre contiene roles globales y `departmentMemberships` activas e históricas, ordenadas por `joinedAt DESC, id ASC`; registro devuelve `[]`. Login, perfil y administración usan la misma proyección segura. El canje conserva `InvitationRedemptionDTO`. La gestión interna de altas/bajas pertenece a `organization`; no existen endpoints nuevos de pertenencias ni auditoría administrativa completa RF18. [ADR-012](../adr/ADR-012-gestion-usuarios-perfiles-y-administracion.md) y [ADR-013](../adr/ADR-013-pertenencias-usuarios-departamentos.md).

## Validación y visualización

Utiliza Node **24.22.3** y npm **11.19.1**. Las herramientas están aisladas en
[`tools/openapi/`](../../tools/openapi/README.md), con Redocly CLI **2.16.0**, un
override de `styled-components` **6.6.0** y el árbol completo fijado en su lockfile.
No se instalan dependencias en el frontend ni en el backend.

Desde la raíz, tanto en Windows como en Linux:

```sh
npm --prefix tools/openapi ci
npm --prefix tools/openapi run check
```

`check` conserva el orden de CI: lint de la fuente, generación del YAML y HTML,
lint del YAML generado y `git diff --exit-code -- docs/api/openapi.yaml docs/api/openapi.html`.
Un fallo detiene el proceso y conserva su código de salida. Para editar el contrato,
usa `npm --prefix tools/openapi run generate` y revisa el diff de ambos derivados;
`npm --prefix tools/openapi run validate` valida la fuente y el YAML existente sin
regenerarlos. No edites los artefactos a mano ni ejecutes Redocly mediante una
instalación flotante de `npx`: fijar solo la versión de la CLI no fija sus dependencias.

CI comprueba que ambos derivados coinciden con la fuente y la plantilla. Redocly comprueba estructura y referencias. Se retiran las comprobaciones particulares de inventario y casos negativos, y el cotejo automático de capturas HTTP con esquemas de Mapas y Activos. Las suites Java conservan aserciones de autorización, nulabilidad, serialización y privacidad. La validación de Docker Compose sigue ejecutándose después de las comprobaciones OpenAPI.

## Reportes e incidencias operativas

| Recurso                                  | Lectura                                                                                                                             | Escritura                                                                                                                                                  |
| ---------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| /reports y /reports/mine                 | Bandeja global y reportes propios, respectivamente                                                                                  | Alta por cualquier cuenta verificada                                                                                                                       |
| Detalle e historial del Report           | Titular, personal global y, para validados, coordinación o técnico elegible                                                         | Corrección con If-Match por titular o personal global en REPORTED                                                                                          |
| Revisiones, resultado y respuestas       | Revisiones internas para personal global. Resultado y respuestas con el ámbito del detalle del reporte                              | Revisa personal global ajeno al reporte. Responde su titular                                                                                               |
| Fotografías del Report                   | Listado, metadatos y contenido en el ámbito del reporte. Autoría redactada en la lectura contextual de reportes ajenos              | Titular o personal global en REPORTED o AWAITING_INFORMATION. Hasta cinco activas por reporte                                                              |
| Candidatos y reasociación del Report     | Candidatos para personal global                                                                                                     | Asociación por personal global, incluso si es titular                                                                                                      |
| /incidents y /incidents/departmental     | Bandeja global y bandeja por coordinación vigente. En detalle y miembros, el coordinador solo recibe recuentos y reportes validados | El expediente se abre en el alta de Report                                                                                                                 |
| Prioridad de Incident                    | Personal global y coordinador vigente del departamento responsable                                                                  | En PENDING, personal global. En ASSIGNED_TO_DEPARTMENT, ADMIN o coordinación antes del primer trabajo. Se excluye al actor con reporte propio no rechazado |
| Departamento e historial de derivaciones | Historial interno para personal global. El seguimiento comunicable solo expone destino y fecha                                      | Derivación y transferencia antes del primer trabajo por personal global sin reporte propio no rechazado                                                    |
| /map/incidents                           | Un punto por expediente operativo visible. El titular con un validado propio ve su ubicación operativa exacta                       | Consulta                                                                                                                                                   |

El reporte en REPORTED admite corrección de contenido. `If-Match` contiene la ETag fuerte del detalle autorizado (428 si falta, 412 si está obsoleta). Revisiones y respuestas utilizan `expectedReportVersion`. La primera validación además exige la categoría y `expectedIncidentVersion`. Priorizar utiliza la versión de la incidencia. `GET /reports/{reportId}/review-outcome` incluye `latestReview: null` hasta la primera revisión.

Las rutas del cliente Expo y de los escenarios k6 de la versión anterior requieren adaptación independiente. El contrato de lectura y los estados de error se encuentran en las [operaciones de reportes e incidencias](openapi/paths/incidencias.yaml), [Evidencias](openapi/paths/evidencias.yaml), [Tramitación](openapi/paths/tramitacion.yaml) y [Mapas](openapi/paths/mapas.yaml).

### Trabajo municipal

La bandeja `GET /incidents/assigned-to-me` solo incluye asignaciones activas ejecutables. La versión de cada expediente sirve como `expectedIncidentVersion`. En una sustitución se incluye además `expectedAssignmentId`. La aceptación efectiva cambia la versión aunque mantenga el estado. Las acciones posteriores requieren releer el expediente. Un conflicto de versión devuelve 409.

Los identificadores de organización, asignaciones, transiciones, comentarios y evidencias técnicas se envían como UUID completos con sus cinco grupos separados por guiones. Los valores abreviados devuelven 400. El detalle de asignación y las transiciones se consultan bajo el expediente. El técnico solo conserva acceso por esa vía mientras sigue siendo elegible. La respuesta de resolución contiene el hecho creado y su Location, aunque una consulta posterior pueda devolver 404. Las lecturas de supervisión mantienen el historial completo. [Operaciones de trabajo](openapi/paths/tramitacion.yaml).

### Permisos durante la ejecución

| Recurso o acción           | Titular del reporte                                                                                 | OPERATOR / ADMIN                                                                      | Coordinación vigente                                      | Técnico elegible                                                                              |
| -------------------------- | --------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- | --------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| Reporte y fotos ciudadanas | Lee su reporte en cualquier estado. Corrige o aporta fotos según las reglas del reporte.            | Lectura global y escrituras de reporte según su estado.                               | Lee validados de su departamento con identidad redactada. | Lee validados del expediente asignado con identidad redactada.                                |
| Mapa                       | Posición exacta de un expediente con reporte propio validado.                                       | Posición exacta y detalle municipal.                                                  | Posición exacta y detalle en su departamento.             | Posición exacta y detalle durante el trabajo activo.                                          |
| Comentarios municipales    | Consulta las comunicaciones PUBLIC en su reporte validado desde la asociación.                      | Lee ambas visibilidades. Publica hasta el cierre.                                     | Igual en su ámbito.                                       | Lee ambas y publica INTERNAL durante el trabajo, incluso antes de la aceptación.              |
| Fotos del trabajo          | La titularidad solo da acceso a las fotos del reporte.                                              | Lectura histórica. ADMIN puede retirar durante el trabajo aceptado.                   | Lectura histórica y retirada durante el trabajo aceptado. | Lee las fotos activas de su asignación. Tras la aceptación puede subir y retirar las propias. |
| Seguimiento                | Obtiene hechos individuales. Tras validar, también la evolución del expediente desde la asociación. | Acceso al seguimiento del reporte y al historial municipal por sus respectivas rutas. | Seguimiento redactado de reportes validados.              | Seguimiento redactado de reportes validados del expediente asignado.                          |

Una comunicación PUBLIC exige un reporte validado y un autor municipal sin reporte propio no rechazado en el expediente. El comentario se conserva tal como se publicó. Las correcciones se añaden mediante otro comentario. El texto se entrega como texto plano. La institución conserva la responsabilidad sobre datos personales presentes en el texto o en la imagen.

La colección de fotografías técnicas cuelga de cada asignación. Un trabajo nuevo comienza con su propia colección. El contenido se sirve mediante descarga autenticada y se vuelve a comprobar el permiso tras leer los bytes. Una revocación posterior al inicio de la respuesta solo afecta a solicitudes posteriores. [Contrato de evidencias](openapi/paths/evidencias.yaml).
