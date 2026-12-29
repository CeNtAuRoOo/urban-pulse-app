---
name: urbanpulse-api-integration
description: Integrate, refactor or review the UrbanPulse Expo frontend against the implemented municipal, audit and urban context REST APIs. Use for HTTP clients, OpenAPI DTOs, authentication, contextual authorization, ETags, versioned mutations, pagination, maps, private attachments, eventual audit history and error handling.
---

# UrbanPulse: integración de las API REST

## 1. Fuentes y alcance

- Lee `AGENTS.md`, `README.md`, `docs/api/README.md`, `docs/domain-model.md`, `docs/pending.md` y las decisiones aplicables. Sigue los contratos y esquemas modulares realmente importados en `docs/api/backend/base-openapi.yaml`, `docs/api/audit-service/openapi.yaml` y `docs/api/urban-context-service/openapi.json`. Contrasta los controladores, DTO, seguridad y pruebas de los servidores cuando exista una duda.
- Identifica las operaciones implementadas, sus métodos, cuerpos, respuestas, tipos, permisos y precondiciones antes de diseñar el acceso a datos. Una ruta de diseño, un diagrama o una vista antigua no demuestra que exista una API utilizable.
- Relaciona cada recorrido con los recursos y operaciones efectivas. Si el contrato y el servidor discrepan, documenta el caso con referencias y no inventes una adaptación. No modifiques el backend, los contratos ni la infraestructura para acomodar el frontend sin autorización.
- Para los casos de uso y la autorización contextual, aplica `urbanpulse-incident-workflows`. Complementa con `expo-overview`, `expo-data-fetching`, `vercel-react-native-skills` y la documentación oficial o Context7 según la tecnología efectiva.

## 2. Arquitectura del cliente y orígenes

- Conserva una única base de código universal Expo conforme a ADR-003 y ADR-008. Separa los servicios HTTP, tipos de transporte, estado remoto, lógica de presentación y componentes. Puedes reorganizar o reemplazar el cliente anterior si el encargo lo permite; reutiliza las piezas que sigan siendo correctas, no sus contratos obsoletos.
- Mantén un transporte común con tres orígenes. Distingue dominio municipal (`EXPO_PUBLIC_API_URL`, puerto local 8080), Audit Service (`EXPO_PUBLIC_AUDIT_API_URL`, puerto local 8081) y contexto urbano (`EXPO_PUBLIC_CONTEXT_API_URL`, puerto local 8083). Los tres exponen su API pública bajo `/api/v1`. Construye las URL respetando la configuración del proyecto sin duplicar prefijos. El frontend no llama a `/internal/v1`, sondas de servicio, RabbitMQ, bases de datos ni almacenamiento privado directamente.
- No incluyas secretos, credenciales técnicas, claves S3, claves JWT ni configuraciones productivas en variables `EXPO_PUBLIC_*`, bundles, logs o pruebas. Las URL públicas no son secretos. Verifica los orígenes y CORS desde el navegador y la configuración equivalente de las plataformas nativas.
- Centraliza el tratamiento de peticiones, respuestas, autenticación, abortos y errores, sin ocultar la diferencia entre servicios. Utiliza dependencias y patrones adecuados al SDK vigente; si cambias la estrategia de estado remoto o el cliente HTTP, justifica el cambio y mantén la instalación reproducible.
- Usa tipos fieles a los DTO de red, sin presentar entidades internas como respuestas REST. Puedes generar tipos a partir de los contratos publicados si resulta útil, evitando fuentes duplicadas y cambios en backend. Conserva los nombres de campos y enums en la frontera, traduce únicamente sus etiquetas de presentación.

## 3. Identidad, sesión y autorización

- El dominio atiende el registro y el login. El cliente obtiene de `TokenDTO` el Bearer para las tres API. No envíes inadvertidamente un token obsoleto a registro/login. Gestiona verificación de correo, reenvío, caducidad de cuenta y canje de invitaciones según sus respuestas reales. Una emisión de correo o invitación no garantiza su recepción.
- Trata el JWT como credencial, no como prueba suficiente de autorización. Consulta la identidad de sesión y `/users/me`, y las pertenencias vigentes mediante sus recursos propios (`/users/me/department-memberships`). Los roles globales no incluyen las pertenencias departamentales; una cuenta puede acumular permisos. No supongas que un rol almacenado localmente siga vigente.
- Protege la restauración de sesión y la navegación: evita mostrar datos privados antes de resolver identidad y ámbito; cancela peticiones obsoletas y limpia datos, imágenes, validadores y cachés privados al cerrar o cambiar sesión, o cuando pierdas acceso. Usa mecanismos de almacenamiento apropiados a cada plataforma (p. ej., SecureStore en nativo si corresponde) y justifica cualquier cambio de persistencia; no expongas credenciales en URLs, logs o mensajes.
- Gestiona `401` según el origen, operación y contrato, evitando bucles de redirección; `403` expresa denegación, y `404` puede ocultar un recurso no autorizado. No trates toda denegación de un recurso como cierre de sesión. El backend revalida permisos y es la autoridad; ocultar o desactivar botones es solo UX.
- No inventes refresh tokens, renovación, recuperación de contraseña o funciones de administración de credenciales si no están publicadas. El cambio de contraseña revoca JWT anteriores: revalida la sesión y dirige al usuario al flujo que corresponda.

## 4. Peticiones, tipos y errores

- Envía `Authorization: Bearer ...` donde corresponda. Para JSON utiliza los tipos de contenido y negociación establecidos y admite `application/problem+json`. Lee el estado y las cabeceras antes de interpretar una respuesta; `204` y `304` carecen de cuerpo. Respeta `Location`, `ETag`, `Retry-After` y demás cabeceras contratadas.
- Conserva UUID completos e identificadores de cada recurso. Distingue propiedad omitida, `null` explícito, cadena vacía y lista vacía. Respeta límites, unidades, instantes UTC, coordenadas y recorte por campo; evita validar únicamente por longitud UTF-16 cuando el contrato cuenta puntos de código. No reescribas instantes de precisión superior a milisegundos cuando deban conservarse exactamente.
- Construye consultas únicamente con filtros, valores, orden y parámetros declarados. Omite valores ausentes cuando así lo exige la API, no dupliques parámetros ni inventes filtros. No conviertas una colección paginada en un resumen general con datos incompletos.
- Interpreta errores por estado HTTP y `code` documentado. Conserva `requestId` como referencia de soporte sin mostrar datos internos o sensibles. Presenta mensajes accionables, conserva los datos introducidos cuando sea seguro y distingue error de validación, conflicto, falta de acceso, red y servicio no disponible.
- Trata `409` como conflicto de negocio o versión según el código; `412` como representación obsoleta, `428` como precondición ausente, `413`/`422` como límites o reglas del recurso, `429` con su `Retry-After`, y `500`/`503` como fallo interno o de dependencia. Ante resultado incierto de una escritura, consulta el recurso o colección antes de decidir si repetir; no reintentes automáticamente POST, PATCH u otras mutaciones sin garantía contractual. Evita dobles envíos.

## 5. Identidad, concurrencia y actualización de recursos

- `Report` e `Incident` tienen UUID y versiones independientes. El alta se realiza en `POST /reports`, no en la antigua creación de incidencias. La asociación actual puede cambiar y la representación de un reporte incluye datos del expediente.
- Para corregir un reporte, obtén su detalle autorizado y conserva literalmente su ETag fuerte, incluidas las comillas. Envía ese valor en `If-Match`; no lo reconstruyas a partir de `version`, no lo mezcles con la ETag de otro usuario o recurso. Usa `If-None-Match` solo con una representación compatible en caché; ante `304` conserva esa representación y no intentes parsear un cuerpo.
- Para revisiones y respuestas utiliza `expectedReportVersion`; la primera validación exige además la categoría y `expectedIncidentVersion`. Las decisiones operativas usan la versión de incidencia y, cuando proceda, la asignación observada (`expectedAssignmentId`). Revisa cada esquema: no envíes la versión del agregado equivocado.
- La reasociación de `PUT /reports/{reportId}/incident` exige el origen observado y las versiones de reporte, origen y destino. Devuelve el reporte sin ETag; vuelve a obtenerla mediante GET antes de una corrección. La prioridad, categoría, aceptación, asociación o permisos pueden cambiar representaciones y acciones aunque no cambie el estado mostrado.
- A partir de una mutación confirmada, utiliza su respuesta y refresca las consultas relacionadas (detalle, listados, miembros, mapas, permisos, asignaciones o históricos) según el alcance. Frente a conflicto, relee datos y precondiciones, muestra lo que cambió y pide confirmar una nueva decisión si procede. No reenvíes ciegamente con la versión más reciente ni fabriques la transición.

## 6. Colecciones, filtros y estado remoto

- Distingue endpoints por página (`page` desde 1, `pageSize`, `totalItems` y `totalPages`) de endpoints por cursor (`pageSize` y `pagination.nextCursor`). Consulta el inventario de `docs/api/README.md`; los reportes propios y el historial de auditoría usan cursor, las bandejas administrativas de reportes e incidencias usan página.
- El cursor es opaco: omítelo en la primera lectura, conserva literalmente el que devuelve el servidor y usa los mismos filtros, orden, ámbito, sujeto y tamaño. Termina con `nextCursor: null`. Descarta las continuaciones al modificar consultas, permisos o identidad; ante expiración o incompatibilidad, reinicia la lectura cuando haya acceso.
- Una colección autorizada con `data: []` es un éxito sin resultados. Diferencia carga inicial, recarga, siguiente página, error parcial y vacío. Evita acumular duplicados, procesar respuestas tardías de filtros anteriores y sobrescribir datos de otro usuario. Si hay altas, bajas o reasociaciones, no presupongas una instantánea entre páginas.
- No descargues innecesariamente todos los reportes, expedientes o activos. Usa paginación, límites y virtualización donde corresponda. Conserva filtros al navegar al detalle y controla el estado de selección y búsqueda para evitar solicitudes redundantes.

## 7. Fotografías, mapa y contexto

- Las fotos del reporte y las de una asignación son colecciones independientes, privadas y con permisos propios. Consulta `docs/api/backend/paths/evidencias.yaml` y aplica límites vigentes: JPEG/PNG, hasta cinco activas por padre, límites de bytes y descripción de hasta 300 puntos de código. Envía multipart con un único `file` y `description` opcional, sin campos repetidos ni parámetros de consulta; deja que la implementación HTTP establezca correctamente el boundary.
- La carga, descarga y retirada utilizan las rutas autorizadas del dominio. No construyas URL de bucket ni uses tokens en URL. Presenta imágenes mediante una solución compatible con autenticación y cada plataforma; libera objetos/archivos temporales y no reutilices una imagen privada tras perder permiso. No infieras éxito ante fallo incierto: consulta la colección antes de reenviar.
- El mapa devuelve puntos y agrupaciones ya autorizados, con precisión exacta o aproximada. No reconstruyas ubicaciones privadas ni deduzcas acceso al detalle por las coordenadas. Respeta `canAccessPrivateDetail` y el contrato, límites del viewport/zoom y `MAP_RESULT_LIMIT`; ofrece zoom/filtros y controla las solicitudes ante desplazamientos.
- El catálogo `/urban-assets` del origen de contexto permite listado por cursor o proximidad con parámetros propios; no mezcles sus modos. Respeta CRS, orden de coordenadas y unidades: la API del mapa usa WGS84 y `geom` del activo es WKT en EPSG:25830. No inventes reproyecciones, proveedores, asociaciones ni datos contextuales. Aplica RF26: la ausencia de contexto externo no bloquea un alta válida.

## 8. Auditoría eventual

- Consulta `GET /reports/{reportId}/history` exclusivamente contra Audit Service con el mismo Bearer del dominio. El registro general (`/audit-events`, su detalle y `/audit-statistics`) está separado del historial funcional y exige ADMIN o AUDITOR según el contrato. No inicies sesión en auditoría.
- El detalle y las mutaciones se confirman en dominio y la entrega a auditoría es eventual. Un `200` vacío, parcial o un `404` de un evento aún no ingerido no implica que la escritura haya fallado. Presenta el resultado confirmado, permite refrescar y, cuando proceda, realiza relectura acotada del historial desde el principio deduplicando por UUID: un hecho puede aparecer con un instante anterior al último leído. No repitas mutaciones para acelerar la entrega.
- Preserva el ámbito vigente y la visibilidad que devuelve auditoría. Ante `401`/`403`/`404`, actúa según la denegación sin sondeo indefinido; ante `503` ofrece reintento de lectura acotado y no presentes datos privados como actualizados si no puede verificarse su acceso.
- Las estadísticas generales aceptan un intervalo de hasta 31 fechas UTC inclusivas y sus filtros deben coincidir con los del registro general. No confundas hechos de auditoría con indicadores operativos, ni datos no ingeridos con cero actividad.

## 9. Verificación y entrega

- Sigue `urbanpulse-frontend-qa`: cubre peticiones correctas, estados de sesión, límites y errores, cambios rápidos de filtros, permisos, conflictos, evidencias y convergencia eventual. Usa dobles aislados para casos controlados y datos sintéticos con ambas API reales para los recorridos integrados; no simules capacidades pendientes como reales.
- Registra operaciones y versiones del contrato comprobadas, supuestos, discrepancias y bloqueos, así como pruebas pasadas, fallidas y no ejecutadas. Actualiza la documentación del cliente si cambia su integración, sin cambiar contratos o reglas de negocio para cuadrar con una vista.
