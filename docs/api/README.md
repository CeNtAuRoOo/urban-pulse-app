# Consumir la API de UrbanPulse

Las fuentes se organizan por la API que expone cada servicio. [backend/](backend/) contiene la API pública municipal, [audit-service/](audit-service/) las consultas públicas de auditoría e [internal/](internal/) la comunicación entre servicios. El cliente web solo usa las dos API públicas.

El [contrato de dominio](backend/base-openapi.yaml) reúne las operaciones implementadas bajo `/api/v1`. Sus [rutas](backend/paths/), [esquemas](backend/components/schemas/), [parámetros](backend/components/parameters.yaml) y [respuestas](backend/components/responses.yaml) son las fuentes de edición. El YAML completo y la referencia navegable se [generan en local](#validar-y-regenerar). Los borradores que no se importan en la entrada principal quedan fuera del contrato.

## Elegir el servicio y el permiso

| Base en el entorno local integrado | Operaciones | Autoridad |
| --- | --- | --- |
| [Dominio](backend/base-openapi.yaml) en `http://127.0.0.1:8080/api/v1` | Identidad, permisos, organización, catálogos, reportes, incidencias, trabajo, evidencias, mapa y activos | El dominio consulta cuenta, versión de credencial, roles y ámbito vigentes en su propia base |
| [Auditoría](audit-service/openapi.yaml) en `http://127.0.0.1:8081/api/v1` | `GET /reports/{reportId}/history` y consulta general mediante `GET /audit-events`, `GET /audit-events/{eventId}` y `GET /audit-statistics` | El historial aplica el acceso al reporte. Solo ADMIN o AUDITOR pueden consultar el registro general y sus agregados |
| [Canal interno](internal/openapi.yaml) en `http://127.0.0.1:8080/internal/v1/audit-access` | `GET /me`, `GET /reports/{reportId}/history-context` y `GET /health` | Servicio de auditoría con clave técnica y, salvo en la sonda, Bearer original. Red restringida, sin CORS |
| [Contexto urbano](urban-context/openapi.yaml) en `http://127.0.0.1:8082/api/v1/urban-context` | Catálogo de datasets, features urbanos, áreas administrativas y observaciones AEMET | Bearer JWT HMAC-SHA256. El servicio es solo validador (Resource Server); no emite tokens. El backend principal también consume por gRPC (`UrbanContextService`) |

El personal global que tramita expedientes comprende OPERATOR y ADMIN. AUDITOR por sí solo permite la lectura general de auditoría y no confiere acceso operativo. El titular ve sus reportes. La coordinación debe estar vigente en el departamento responsable. El técnico necesita una asignación individual o de equipo que siga siendo ejecutable. En estos dos últimos ámbitos solo se muestran los reportes validados ajenos y se oculta la identidad del informante. La [matriz de ejecución](#permisos-durante-la-ejecución) detalla las diferencias.

En [integración](../testing.md#verificación-automática) el segundo servicio consume los hechos reales del dominio. En el [ensayo independiente](../../audit-service/README.md) las decisiones de identidad vienen de un doble y los eventos son sintéticos. No se inicia sesión en auditoría.

## Peticiones y errores

Usa `Authorization: Bearer <JWT>`. El dominio firma JWT HS256 de 7.200 s por defecto. Un Bearer opcional inválido también se rechaza en registro y login. Los recursos de negocio requieren correo verificado. La identidad y el permiso se vuelven a comprobar en las escrituras tras adquirir los bloqueos correspondientes. Un rol incluido en una representación o un cursor no conceden acceso.

Las representaciones JSON se sirven en UTF-8. Envía `Content-Type: application/json` y admite `application/json` y `application/problem+json` en `Accept`. Una escritura que devuelve una representación rechaza una negociación incompatible antes de mutar. Las respuestas 204 carecen de cuerpo. Los DTO distinguen una propiedad omitida de un `null` explícito.

- El presupuesto de entrada se aplica a los bytes del cuerpo, también sin `Content-Length`. Los cinco POST de autenticación y los tres de invitaciones tienen 16 KiB. Las demás escrituras JSON tienen 64 KiB, incluidos los PATCH. Los límites de lectura no habilitan un cuerpo en reenvío, revocación ni en las bajas de pertenencia que exigen cuerpo vacío.
- Usa UUID completos con cinco grupos de dígitos hexadecimales. Envía una sola vez cada parámetro de consulta declarado y un único valor de `sort`, por ejemplo `priority,desc`. Los booleanos se escriben `true` y `false`. Los valores predeterminados se aplican si se omite el parámetro. La única excepción para blancos es `type` en activos.
- Los textos de negocio rechazan NUL y sustitutos Unicode aislados antes del recorte específico del campo. Los límites de longitud se expresan en puntos de código. Los filtros temporales comparan los extremos inclusivos originales con la precisión de microsegundos de la base.

Los errores de la API usan `application/problem+json`. Incluyen `status`, `code` y `requestId` para diagnóstico. El servidor genera este último y solo admite delegación por el canal técnico autenticado. No envíes credenciales ni datos personales con una incidencia de soporte.

| HTTP | Interpretación |
| --- | --- |
| 400 | `INVALID_PARAMETER` en dominio o `INVALID_QUERY` en auditoría para rutas y consultas inválidas. `INVALID_JSON` para cuerpos ilegibles. La estructura multipart también puede ser inválida |
| 401, 403, 404 | Credencial ausente o inválida con `WWW-Authenticate: Bearer`, permiso insuficiente o recurso inexistente u oculto según el ámbito |
| 405, 406, 415 | Método no admitido con `Allow`, respuesta no aceptable o tipo de entrada no admitido |
| 409, 412, 428 | Conflicto de negocio o versión, precondición obsoleta o precondición obligatoria ausente |
| 413, 422 | `PAYLOAD_TOO_LARGE` al exceder el límite de entrada o datos interpretables que incumplen reglas del recurso |
| 429 | Cuota local agotada. Respetar `Retry-After` |
| 500, 503 | Error interno o dependencia no disponible. Consultar el estado antes de repetir una escritura de resultado incierto |

## Recorrer colecciones

Una lista autorizada sin resultados devuelve 200 con `data: []`. El tamaño ordinario `pageSize` es 20, entre 1 y 100. Cada petición vuelve a comprobar permisos. No existe una instantánea común a varias peticiones.

**Por número de página.** Envía `page` desde 1. El desplazamiento `(page - 1) × pageSize` admite hasta 2.147.483.647. Si se supera, se devuelve 400 INVALID_PARAMETER. Los totales son exactos para el mismo conjunto autorizado y filtrado. En usuarios e invitaciones las filas, los roles, las asociaciones y el total comparten la instantánea de lectura de la petición. El estado de invitación se evalúa con un único instante.

```http
GET /api/v1/categories?active=true&page=1&pageSize=20
```

```json
{"data":[],"pagination":{"page":1,"pageSize":20,"totalItems":0,"totalPages":0}}
```

**Por cursor.** En la primera petición omite `cursor`. En las siguientes envía el valor opaco de `pagination.nextCursor` con idénticos tamaño, ámbito, sujeto, padre, filtros y orden. Termina al recibir `null`. Una continuación caducada a los 15 minutos, alterada o incompatible con la asociación devuelve 400 si aún hay acceso. Si se pierde el permiso se aplica la denegación ordinaria. La página puede cambiar con las altas, bajas o reasociaciones.

```http
GET /api/v1/users/me/department-memberships?active=true&pageSize=20
```

```json
{"data":[],"pagination":{"pageSize":20,"nextCursor":null}}
```

| Colección | Método | Orden y desempate |
| --- | --- | --- |
| Usuarios e invitaciones | Página | `createdAt DESC` y después `id ASC` en usuarios, `id DESC` en invitaciones |
| Categorías y departamentos | Página | `name ASC, id ASC`. `active` ausente incluye activos e inactivos |
| Equipos, miembros y técnicos | Página | Nombre en minúsculas, alta de adscripción o nombre visible en minúsculas, respectivamente, después UUID. Todo ascendente |
| Reportes administrativos y asociados a una incidencia | Página | `createdAt DESC, id DESC` |
| Incidencias globales y departamentales, asignadas al actor | Página | Creación o asignación descendente y UUID del expediente descendente. `sort` permite anteponer prioridad ascendente o descendente, nulos al final |
| Mis reportes | Cursor | `createdAt DESC, id DESC` |
| Pertenencias departamentales | Cursor | `joinedAt DESC, id ASC` |
| Revisiones, prioridades, respuestas, derivaciones, asignaciones y cambios de estado | Cursor | Fecha del hecho y UUID descendentes |
| Comentarios de reporte y de incidencia | Cursor | `createdAt ASC, id ASC` |
| Historial funcional y registro general de auditoría | Cursor | `occurredAt` y UUID ascendentes en historial, ambos descendentes en registro general |
| Catálogo de activos | Cursor | Identificador numérico ascendente. `pageSize` admite hasta 500 |

Las fotos activas, el ranking de duplicados, el mapa y la proximidad tienen límites propios. Los detalles, la última revisión y los agregados estadísticos se consultan directamente.

## Identidad y permisos

| Método | Ruta bajo `/api/v1` | Estado y comportamiento |
| --- | --- | --- |
| `POST` | `/auth/register` | `201 TokenDTO`, crea `CITIZEN` y cuenta pendiente de confirmar correo |
| `POST` | `/auth/login` | `200 TokenDTO`; credenciales incorrectas `401` genérico |
| `POST` | `/users/me/password-changes` | `204`, revoca JWT anteriores incrementando `tokenVersion` |
| `POST` | `/auth/email-verifications/confirm` | `204`; código decimal de ocho dígitos protegido por HMAC |
| `POST` | `/auth/email-verifications/resend` | `202` solicitud de entrega, `204` si ya verificado, `410` si expiró la cuenta |

El registro y el login entregan `TokenDTO` con `accessToken`, tipo, duración e identidad de sesión (`id`, `displayName`, `emailVerified` y `roles` globales). Una contraseña nueva requiere ocho puntos de código como mínimo y hasta 72 bytes UTF-8. No se recorta ni normaliza. Para login y comprobación de la contraseña actual se conservan las credenciales anteriores.

El código de correo dura hasta diez minutos y la cuenta pendiente hasta 24 h. El envío se solicita tras la confirmación SQL. El mismo JWT permite acceder al negocio tras verificar el correo si la credencial sigue vigente. [Reglas de identidad](../design-docs/DD-001-identidad.md).

- `GET /users` devuelve al administrador un resumen por cuenta sin correo. `role` permite buscar también pertenencias departamentales vigentes. `GET /users/me` y `GET /users/{userId}` devuelven el detalle de cuenta al titular y a ADMIN respectivamente.
- `PATCH /users/me` admite solo `displayName`, de 2 a 120 puntos de código una vez recortado. `PATCH /users/{userId}` admite solo `active` para administración. `LAST_ACTIVE_ADMIN` protege al último administrador activo y verificado.
- `GET /users/me/department-memberships` y `GET /users/{userId}/department-memberships` devuelven los episodios al titular y a ADMIN, respectivamente. Sin `active` se incluyen reingresos y bajas. Guarda el `id` del episodio, distinto del identificador de usuario y de cada adscripción a equipo.
- Con ese identificador, ADMIN puede finalizar la pertenencia mediante `POST /departments/{departmentId}/memberships/{membershipId}/termination`. Se cierran también sus adscripciones vigentes. Para finalizar solo una de ellas usa su propio UUID en `POST /departments/{departmentId}/teams/{teamId}/members/{membershipId}/termination`. No se puede dejar sin cobertura un trabajo activo. [Organización](backend/paths/organizacion.yaml).

### Invitaciones

| Método | Ruta bajo `/api/v1` | Autorización | Respuesta |
| --- | --- | --- | --- |
| `POST` | `/staff-invitations` | `ADMIN` activo y verificado | `201 InvitationDTO`, `Location` |
| `GET` | `/staff-invitations` | `ADMIN` activo y verificado | `200 InvitationPageDTO` |
| `GET` | `/staff-invitations/{invitationId}` | `ADMIN` activo y verificado | `200 InvitationDTO` |
| `POST` | `/staff-invitations/{invitationId}/revocations` | `ADMIN` activo y verificado | `204` |
| `POST` | `/users/me/staff-invitation-redemptions` | `CITIZEN` activo y verificado | `200 InvitationRedemptionDTO` |

El permiso global OPERATOR, ADMIN o AUDITOR se solicita sin `departmentId`. TECHNICIAN y DEPARTMENT_COORDINATOR requieren departamento activo. El código de 256 bits se envía por correo tras la confirmación SQL. Se conserva su HMAC, con caducidad predeterminada de siete días. El 201 confirma la emisión, sin garantía de recepción del correo. El canje exige cuenta verificada con el correo indicado y concede el permiso en la misma transacción que el consumo y su auditoría.

Una invitación pendiente puede figurar como ACTIVE aunque el reloj esté atrasado. Solo puede canjearse o revocarse en `[createdAt, expiresAt)`. Un código no utilizable o ajeno produce `422 INVALID_INVITATION_CODE`. Revocar fuera del intervalo produce `409 INVITATION_NOT_ACTIVE`. Un permiso ya vigente produce 409 sin consumir el código. Los filtros, cuotas por IP y cuenta y errores específicos constan en [invitaciones](backend/paths/invitaciones.yaml).

## Catálogos municipales

Las lecturas de categorías y departamentos requieren cuenta activa y verificada. Las altas y los cambios requieren ADMIN. El detalle se obtiene por UUID. La baja lógica conserva las referencias y el histórico. El alta devuelve 201 y `Location`. En PATCH solo se modifican los campos enviados. Un `null` explícito da 400 y un objeto vacío da 422.

La [categoría](backend/components/schemas/catalogos.yaml) tiene `id`, `name`, `description` y `active`. La descripción se devuelve incluso si es nula. El departamento incluye además `code`. Su nombre admite 2–120 puntos de código y su código 2–20 letras ASCII, números, guiones o guiones bajos. Se recortan los bordes antes de comprobar estos límites. El código se convierte a mayúsculas. La unicidad de nombre y código no distingue mayúsculas.

Las colisiones conocidas dan 409 `CATEGORY_DUPLICATE` o `DEPARTMENT_DUPLICATE`. Un departamento con expedientes abiertos asignados no puede desactivarse (`DEPARTMENT_HAS_OPEN_INCIDENTS`). Un fallo SQL de otra naturaleza no se interpreta como duplicado.

## Reportes e incidencias operativas

| Recurso | Lectura | Escritura |
| --- | --- | --- |
| /reports y /reports/mine | Bandeja global y reportes propios, respectivamente | Alta por cualquier cuenta verificada |
| Detalle del reporte e historial funcional en auditoría | Titular, personal global y, para validados, coordinación o técnico elegible | Corrección con If-Match por titular o personal global en REPORTED |
| Revisiones, resultado y respuestas | Revisiones internas para personal global. Resultado y respuestas con el ámbito del detalle del reporte | Revisa personal global ajeno al reporte. Responde su titular |
| Fotografías del Report | Listado, metadatos y contenido en el ámbito del reporte. Autoría redactada en la lectura contextual de reportes ajenos | Titular o personal global en REPORTED o AWAITING_INFORMATION. Hasta cinco activas por reporte |
| Candidatos y reasociación del Report | Candidatos para personal global | Asociación por personal global, incluso si es titular |
| /incidents y /incidents/departmental | Bandeja global y bandeja por coordinación vigente. En detalle y miembros, el coordinador solo recibe recuentos y reportes validados | El expediente se abre en el alta de Report |
| Prioridad de Incident | Personal global y coordinador vigente del departamento responsable | En PENDING, personal global. En ASSIGNED_TO_DEPARTMENT, ADMIN o coordinación antes del primer trabajo. Se excluye al actor con reporte propio no rechazado |
| Departamento e historial de derivaciones | Historial interno para personal global. El seguimiento comunicable solo expone destino y fecha | Derivación y transferencia antes del primer trabajo por personal global sin reporte propio no rechazado |
| /map/incidents | Un punto por expediente operativo visible. El titular con un validado propio ve su ubicación operativa exacta | Consulta |

El reporte en REPORTED admite corrección de contenido. `If-Match` contiene la ETag fuerte del detalle autorizado (428 si falta, 412 si está obsoleta). Revisiones y respuestas utilizan `expectedReportVersion`. La primera validación además exige la categoría y `expectedIncidentVersion`. Priorizar utiliza la versión de la incidencia. `GET /reports/{reportId}/review-outcome` incluye `latestReview: null` hasta la primera revisión.

El detalle permite `If-None-Match` y puede responder 304 sin cuerpo. `PUT /reports/{reportId}/incident` recibe el UUID del origen observado y las versiones de reporte, origen y destino. Devuelve 200 y `ReportDTO` sin ETag. Antes de corregir, obtén el validador fuerte mediante `GET /reports/{reportId}`. Si el origen queda sin reportes se elimina cuando solo conserva el alta. Un comentario interno obliga a archivarlo. La orden conserva trazabilidad sin consultar el servicio de auditoría. [Duplicados y derivación](../design-docs/DD-006-duplicados.md).

### Trabajo municipal

La bandeja `GET /incidents/assigned-to-me` solo incluye asignaciones activas ejecutables. La versión de cada expediente sirve como `expectedIncidentVersion`. En una sustitución se incluye además `expectedAssignmentId`. La aceptación efectiva cambia la versión aunque mantenga el estado. Las acciones posteriores requieren releer el expediente. Un conflicto de versión devuelve 409.

Los identificadores de organización, asignaciones, transiciones, comentarios y evidencias técnicas se envían como UUID completos con sus cinco grupos separados por guiones. Los valores abreviados devuelven 400. El detalle de asignación y las transiciones se consultan bajo el expediente. El técnico solo conserva acceso por esa vía mientras sigue siendo elegible. La respuesta de resolución contiene el hecho creado y su Location, aunque una consulta posterior pueda devolver 404. Las lecturas de supervisión mantienen el historial completo. [Operaciones de trabajo](backend/paths/tramitacion.yaml).

### Permisos durante la ejecución

| Recurso o acción | Titular del reporte | OPERATOR / ADMIN | Coordinación vigente | Técnico elegible |
| --- | --- | --- | --- | --- |
| Reporte y fotos ciudadanas | Lee su reporte en cualquier estado. Corrige o aporta fotos según las reglas del reporte. | Lectura global y escrituras de reporte según su estado. | Lee validados de su departamento con identidad redactada. | Lee validados del expediente asignado con identidad redactada. |
| Mapa | Posición exacta de un expediente con reporte propio validado. | Posición exacta y detalle municipal. | Posición exacta y detalle en su departamento. | Posición exacta y detalle durante el trabajo activo. |
| Comentarios municipales | Consulta las comunicaciones PUBLIC en su reporte validado desde la asociación. | Lee ambas visibilidades. Publica hasta el cierre. | Igual en su ámbito. | Lee ambas y publica INTERNAL durante el trabajo, incluso antes de la aceptación. |
| Fotos del trabajo | La titularidad solo da acceso a las fotos del reporte. | Lectura histórica. ADMIN puede retirar durante el trabajo aceptado. | Lectura histórica y retirada durante el trabajo aceptado. | Lee las fotos activas de su asignación. Tras la aceptación puede subir y retirar las propias. |
| Seguimiento | Obtiene hechos individuales. Tras validar, también la evolución del expediente desde la asociación. | Acceso al seguimiento del reporte y al historial municipal por sus respectivas rutas. | Seguimiento redactado de reportes validados. | Seguimiento redactado de reportes validados del expediente asignado. |

Una comunicación PUBLIC exige un reporte validado y un autor municipal sin reporte propio no rechazado en el expediente. El comentario se conserva tal como se publicó. Las correcciones se añaden mediante otro comentario. El texto se entrega como texto plano. La institución conserva la responsabilidad sobre datos personales presentes en el texto o en la imagen.

### Evidencias

Ambas [colecciones de fotografías](backend/paths/evidencias.yaml) admiten hasta cinco activas por padre. Envía un único `file` JPEG o PNG, con una parte opcional de texto `description` de hasta 300 puntos de código. No se admiten otras partes, repeticiones ni parámetros de consulta. La imagen se limita a 10 MiB de entrada y salida, y la petición multipart a 11 MiB. Se valida el formato real. En el trabajo técnico, un tipo específico debe coincidir con la firma. Se admite su ausencia o `application/octet-stream`. En la foto ciudadana prevalece el contenido.

Un usuario que no puede identificar al informante recibe un nombre neutro `evidencia.jpg` o `evidencia.png`, también en `Content-Disposition`. La medida no anonimiza los píxeles ni la descripción. La descarga autenticada revalida el acceso después de leer los bytes. Ante un fallo de confirmación, consulta la colección antes de repetir el envío. El almacenamiento conserva el objeto si el resultado SQL es incierto.

## Activos urbanos

`GET /urban-assets` filtra opcionalmente por `type`. Un tipo vacío o blanco equivale a omitirlo. El catálogo devuelve `data` y `pagination`. Para proximidad envía juntos `latitude`, `longitude` y `radiusMeters`, sin `pageSize` ni `cursor`. Por ejemplo, `/urban-assets?latitude=36.7213&longitude=-4.4214&radiusMeters=250`. El radio es de 1 a 5.000 m.

La consulta espacial transforma el punto WGS84 a EPSG:25830. Un punto no proyectable se rechaza con 400. La respuesta incluye `data` con hasta 500 coincidencias por distancia e identificador y `hasMore` si existe alguna adicional. `geom` es WKT en EPSG:25830. No se publican las columnas privadas de la fuente. [Contrato espacial](backend/paths/contexto-urbano.yaml).

## Historial y registro general

Usa el mismo Bearer contra auditoría. Por ejemplo, para un reporte propio y para un intervalo del registro con permiso general, respectivamente, en el entorno integrado de demostración se pueden solicitar estas lecturas.

```http
GET /api/v1/reports/029b0000-0000-7000-8000-000000000403/history?pageSize=20
Host: 127.0.0.1:8081
Authorization: Bearer <JWT del titular>
```

```http
GET /api/v1/audit-statistics?fromDate=2026-11-01T00:00:00Z&toDate=2026-11-30T23:59:59.999999Z
Host: 127.0.0.1:8081
Authorization: Bearer <JWT de ADMIN o AUDITOR>
```

El historial reúne los hechos públicos del reporte y, cuando está VALIDATED, los de su incidencia actual desde `associatedAt` inclusive. La lectura interna de derivaciones sigue en el dominio. Auditoría valida la autorización antes y después de consultar su propia base. Un contexto que cambia de nuevo devuelve 503. Una denegación o un reporte oculto conserva su error ordinario.

La entrega es eventual. Un 200 puede estar vacío o contener solo una parte de los hechos. Un detalle de evento aún sin ingerir puede devolver 404. Conserva el resultado de la escritura y refresca la lectura desde el principio de forma acotada, deduplicando por `id`. Puede aparecer un evento con fecha anterior al último leído. No repitas una mutación para intentar acelerar la entrega ni sondees indefinidamente una denegación.

Las estadísticas requieren ambos instantes, ordenados y dentro de un máximo de 31 fechas UTC inclusivas. Total y grupos por acción, tipo de recurso y día usan el mismo filtro sobre hechos ingeridos. Los días vacíos se omiten. Si no hay datos, el total es cero y las tres listas están vacías. Consulta [los filtros y ejemplos del servicio](audit-service/openapi.yaml).

## Autorización entre servicios

La API [interna](internal/openapi.yaml) recibe `X-UrbanPulse-Service-Key`. Salvo para la sonda técnica, también exige el Bearer original. `/me` devuelve la identidad, la revisión de permisos y la capacidad de leer auditoría. El contexto de historial resuelve la asociación vigente, las versiones, la inclusión de hechos de incidencia y la visibilidad del titular. El técnico necesita una asignación individual o pertenencia vigente al equipo ejecutor. El rol `AUDITOR` por sí solo no da acceso al reporte.

El dominio obtiene hasta 1.001 destinos para detectar si se supera el límite de 1.000. El cliente HTTP no sigue redirecciones. Usa 2 s de conexión y 3 s de lectura. Ambos extremos limitan la respuesta a 1.572.864 bytes y rechazan contextos parciales o incoherentes. Las etiquetas ausentes conservan el UUID con el texto «Departamento no disponible».

| Situación | Respuesta de auditoría |
| --- | --- |
| Token ausente, inválido, caducado o revocado/cuenta desactivada | 401 |
| Correo sin verificar o capacidad general denegada | 403 |
| Reporte inexistente/ajeno sin autorización contextual | 404 |
| Backend caído, timeout, respuesta inesperada, error de credencial técnica | 503 |
| Base propia indisponible o contexto cambia dos veces | 503 |

La [revalidación](../architecture.md#autorización-delegada) se realiza antes de entregar los datos. Los errores se devuelven saneados y con `Cache-Control: no-store`. Las [sondas de Actuator](../operations.md#arranque-y-disponibilidad) tienen un propósito operativo y no otorgan permisos.

## Validar y regenerar

Desde la raíz, ejecuta `./scripts/openapi.ps1 -Validate` para validar las fuentes, generar y validar `docs/api/openapi.yaml` y comprobar ejemplos y esquemas. Para generar también `docs/api/openapi.html` usa `./scripts/openapi.ps1`. Ambos archivos quedan fuera de Git. Consulta los [requisitos](../../tools/openapi/README.md) y las [pruebas HTTP con k6](../../k6/README.md).

## Contexto urbano

El microservicio `urban-context` (DD-005, [ADR-020](../adr/ADR-020-contexto-urbano-microservicio.md)) expone REST bajo `/api/v1/urban-context` y gRPC en el puerto 9090. Usa el mismo Bearer que el resto de la plataforma, validado por `SecurityConfig` (REST) y `GrpcJwtInterceptor` (gRPC) contra `JWT_SECRET` (HMAC-SHA256, Base64). El contrato completo está en [urban-context/openapi.yaml](urban-context/openapi.yaml).

**Endpoints REST**

| Método | Ruta bajo `/api/v1/urban-context` | Descripción |
| --- | --- | --- |
| `GET` | `/datasets` | Listado paginado (`page`, `size`, máx. 500). Filtra `is_active = true`. |
| `GET` | `/datasets/{datasetId}` | Detalle por `dataset_id` (string). |
| `GET` | `/features` | Filtros combinables: `type`, `source`, proximidad `lat`/`lon`/`radiusMeters`. |
| `GET` | `/features/{featureId}` | Detalle por `feature_id`. |
| `GET` | `/features/by-source` | Compatibilidad. Filtra por `source_table`. |
| `GET` | `/features/nearest` | Compatibilidad. `lat`, `lon`, `radiusKm`. |
| `GET` | `/neighborhoods` | Barrios (`type = 'barrio'`). Depende de la ingesta. |
| `GET` | `/districts` | Distritos (`type = 'distrito'`). Depende de la ingesta. |
| `GET` | `/areas/lookup` | Barrio/distrito que contiene una posición (`ST_Contains`). |
| `GET` | `/observations` | Observaciones AEMET. Con `featureId`, fetch on-demand si la caché está caducada. |
| `GET` | `/observations/{id}` | Detalle por id interno. |
| `GET` | `/observations/latest` | Última observación de una estación AEMET. |

**Comportamiento y límites**

- **Seguridad**: `Authorization: Bearer <JWT>` en todos los endpoints salvo `/actuator/health`, `/actuator/info`. Un token ausente, inválido o expirado devuelve 401; un `iss` distinto de `urbanpulse` también se rechaza (`JwtValidators.createDefaultWithIssuer`).
- **Paginación**: `page` (0-indexado) y `size` (1..500). Respuesta `PageDTO` con `content`, `total`, `pageSize`, `page`. Una página vacía es 200 con `content: []`.
- **Proximidad**: si llegan `lat`, `lon` y `radiusMeters`, se ejecuta `ST_DWithin` tras transformar de EPSG:4326 a EPSG:25830. `radiusMeters <= 0` devuelve 400.
- **Áreas administrativas**: `type` en `/areas/lookup` es opcional; `204` si ningún polígono contiene la posición. Los endpoints `/neighborhoods` y `/districts` devuelven las filas con `type = 'barrio'`/`'distrito'`; si la ingesta Python no ha cargado esos conjuntos, la respuesta es una página vacía.
- **Observaciones AEMET**: con `featureId`, se consulta AEMET cuando la caché de la estación está caducada (`aemet.cache-ttl`, 30 min por defecto). Si AEMET falla y hay caché stale, se sirve la última versión válida. Sin `featureId`, solo se leen las observaciones ya almacenadas. `from`/`to` en ISO-8601. Estación inexistente en AEMET → 404.
- **Errores**: `ErrorController` mapea `ApiException` a `{error, message}` con el código HTTP correspondiente. Los errores no saneados devuelven 500.

**gRPC**

El servicio `urban.context.v1.UrbanContextService` (puerto 9090) expone `GetFeature`, `SearchFeaturesByGeom`, `ListDatasets`, `LookupAdminArea`, `GetObservations`, `GetLatestObservation`. La autenticación se pasa por metadata `authorization: Bearer <token>`; `grpc.health.v1.Health/Check` es público. El 9090 **no** es HTTP; no debe sondearse con `curl` (sí con `grpcurl -plaintext`).

**Fuera de este contrato**: `GET /actuator/health` y `/actuator/info` son públicos; no forman parte del contrato de negocio. La ingesta Python (barrios, distritos, conjuntos municipales) es un proceso externo (DD-005 §9 paso 2) y no está cubierta por esta API.
