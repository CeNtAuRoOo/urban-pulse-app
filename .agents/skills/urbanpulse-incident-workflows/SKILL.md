---
name: urbanpulse-incident-workflows
description: Design, implement or review UrbanPulse citizen and municipal workflows using the implemented domain, permissions and REST API. Use for reports, incident review, duplicates, priority, department referral, organization, work assignments, maps, attachments, comments, histories and audit views.
---

# UrbanPulse: flujos funcionales por rol

## 1. Fuentes y criterio de alcance

- Antes de definir pantallas o acciones, lee `docs/domain-model.md`, `docs/api/README.md`, `docs/pending.md` (adaptaciones aprobadas y trazabilidad RF01–RF26) y las fuentes OpenAPI efectivas. Comprueba los DD/ADR del módulo, el código y sus pruebas cuando la autorización o transición sea compleja.
- Usa `urbanpulse-api-integration` para HTTP, DTO, permisos técnicos, concurrencia, paginación y auditoría; `impeccable` y las skills de Expo para diseño y navegación; `urbanpulse-frontend-qa` para validación.
- El enunciado describe objetivos, no necesariamente funcionalidades publicadas. No reutilices automáticamente rutas, estados o permisos de las vistas antiguas ni conviertas ideas o endpoints no importados en funciones reales. No amplíes backend ni contrato para satisfacer una pantalla.
- Diseña recorridos completos y navegables, apropiados para las tareas frecuentes de cada actor. Puedes reorganizar las vistas y sus componentes sin cambiar el significado de las operaciones ni la cobertura real. Evita que una interfaz de demostración muestre controles inoperantes, datos ficticios o estados inventados.

## 2. Dos recursos, dos ciclos de vida

El `Report` es el aviso individual del informante: conserva UUID, texto, coordenadas, fechas, versión, fotografías, revisión y asociación vigente. Cada alta crea un reporte y su propia `Incident` con UUID diferente; una incidencia es el expediente municipal que agrupa reportes, mantiene ubicación operativa, categoría, prioridad, departamento y trabajo. Corregir coordenadas de un reporte no mueve automáticamente el expediente.

| Agregado | Estados vigentes |
| --- | --- |
| `ReportStatus` | `REPORTED`, `AWAITING_INFORMATION`, `VALIDATED`, `REJECTED` |
| `IncidentStatus` | `PENDING`, `ASSIGNED_TO_DEPARTMENT`, `WORK_ASSIGNED`, `IN_PROGRESS`, `RESOLVED`, `CLOSED` |

- No fusiones los estados en una única enumeración ni reutilices `ASSIGNED`/`REOPENED` como estados del expediente. Una reapertura es una decisión/transición que devuelve a la cola departamental; el historial puede mostrarla como acontecimiento.
- Diferencia revisión del aviso, prioridad del expediente, derivación al departamento, asignación de trabajo individual/colectiva, aceptación y ejecución. El historial conserva hechos y destinatarios incluso cuando el estado no cambia. `RESOLVED` no equivale a `CLOSED`.
- Un reporte puede tener versiones y estado propios aunque comparta expediente. Una reasociación conserva su identidad, fotos y trazabilidad; la antigua incidencia puede desaparecer o archivarse. No uses el identificador de un agregado como sustituto del otro.

Consulta `docs/design-docs/DD-002-expediente.md` y `docs/adr/ADR-010-ciclo-vida-y-asignaciones.md` para las reglas detalladas.

## 3. Ámbitos y roles

Una misma cuenta conserva `CITIZEN` y puede tener roles globales y pertenencias departamentales simultáneamente. Los permisos dependen del recurso, su estado, el interés propio y la vigencia del ámbito; nunca de una etiqueta aislada. Obtén identidad y pertenencias conforme al contrato y deja al backend revalidar cada operación.

| Rol/ámbito | Recorridos de referencia (no concede por sí solo todos los permisos) |
| --- | --- |
| Informante / ciudadano (`CITIZEN`) | Registro y verificación, perfil, alta geolocalizada, fotografías propias, corrección cuando proceda, respuesta a solicitud de información, consulta de reportes propios, seguimiento y mapa. |
| Personal global (`OPERATOR`) | Bandejas globales de reportes e incidencias, revisión de reportes ajenos, duplicados, clasificación, prioridad, derivación/transferencia y consulta municipal. |
| Administración (`ADMIN`) | Gestión autorizada de usuarios, invitaciones, catálogos, departamentos, pertenencias y equipos; operaciones globales y supervisión/trabajo permitidos; auditoría general. |
| Coordinación vigente (`DEPARTMENT_COORDINATOR`) | Bandeja del departamento activo, reportes validados con datos redactados, gestión de equipos y adscripciones de su ámbito, distribución, supervisión y demás decisiones permitidas en cada estado. |
| Técnico elegible (`TECHNICIAN`) | Bandeja de trabajos activos ejecutables de su asignación individual o equipo vigente; detalle autorizado, aceptación, inicio, comentarios internos, evidencias y resolución según estado y permisos. |
| Auditoría (`AUDITOR`) | Registro general de auditoría, filtros, detalle y estadísticas de auditoría; por sí solo no concede lectura operativa ni acceso a reportes ajenos. |

- No des por implementado un rol `ANALYST`, ni concedas acceso a un técnico por ser miembro de un departamento sin una asignación elegible.
- No crees una jerarquía total de roles ni obligues a elegir un rol excluyente; adapta la navegación y acciones a los permisos reales acumulados. Un cambio de cuenta, pertenencia, asignación o estado puede retirar acceso mientras se usa la aplicación.
- Utiliza las matrices de autorización de `docs/api/README.md` y los esquemas de cada operación. La consulta de un recurso o la visibilidad de un marcador no implican permiso de escritura o consulta de otro recurso relacionado.

## 4. Recorridos y operaciones

Las rutas siguientes son familias de operaciones bajo `/api/v1` que ayudan a encontrar el contrato vigente; no sustituyen los métodos, esquemas, precondiciones, filtros o respuestas definidos en OpenAPI.

### Identidad, permisos y organización (RF01–RF02)

- Cubre los flujos publicados de `/auth`, `/users/me` y `/staff-invitations`: autenticación, verificación de correo, perfil, cambio de contraseña, invitación y canje. No prometas recuperación, bootstrap de administrador, notificaciones de incidencia o renovación de tokens si siguen pendientes.
- Distingue usuarios globales, roles y episodios de pertenencia. ADMIN concede permisos mediante invitaciones y finaliza pertenencias en la ruta correspondiente; un rol departamental exige departamento activo. Respeta restricciones del último ADMIN y del trabajo activo. La coordinación administra equipos/adscripciones autorizados en su departamento, no concede roles globales ni finaliza el episodio departamental.
- Mantén catálogos de categorías, departamentos y equipos con UUID, estado y reglas reales. Desactivar no equivale a eliminar. Conserva referencias e históricos; no ocultes una categoría histórica porque esté inactiva. No ofrezcas DELETE u operaciones inexistentes.

### Reportar, aportar evidencias y seguir (RF03–RF06, RF26)

- Alta mediante `POST /reports`, con título, descripción, posición y categoría opcional según DTO. Separa ubicación elegida de geolocalización del dispositivo; permite alternativa manual válida si se deniega el permiso o falla un proveedor. No supongas que coordenadas sean opcionales.
- Tras el alta utiliza su respuesta confirmada; ofrece añadir fotos privadas en su recurso, respetando los permisos y límites. No presentes los envíos de fotos y el alta como una única operación atómica si el contrato los separa. Si falla una foto, conserva el reporte válido y permite recuperar la operación autorizada.
- La bandeja `/reports/mine` recorre los reportes propios vía cursor. El usuario consulta detalle, resultado de revisión, respuestas, fotos e historial autorizado. Diferencia reportes en revisión de la evolución del expediente; evita fechas, nombres o estadísticas no devueltos por la API.
- Permite corregir el reporte cuando esté `REPORTED` y el usuario esté autorizado; consulta las reglas en OpenAPI y usa su ETag. En `AWAITING_INFORMATION`, el titular responde a la solicitud con la operación de respuestas y puede aportar fotos conforme a las reglas. Las fotos quedan congeladas cuando el reporte se valida o rechaza.

### Revisión municipal y duplicados (RF07, RF09, RF16)

- Las bandejas globales `/reports` y `/incidents` son recursos distintos. Facilita búsqueda, filtros, paginación y detalle sin mezclar los estados ni sustituir datos del servidor por cálculos sobre una página parcial.
- El personal global revisa reportes ajenos mediante `/reports/{reportId}/reviews`: validar, rechazar o solicitar información, con motivo y requisitos del contrato. La primera validación confirma categoría activa y considera las versiones de ambos agregados; las siguientes conservan la clasificación histórica. No permitas autorrevisión. El titular responde mediante las rutas de información.
- Muestra candidatos de duplicado como sugerencias heurísticas, no como IA ni decisiones automáticas. Distingue posición del reporte, operativa y destino. La operación de `/reports/{reportId}/incident` confirma una reasociación humana permitida y requiere el origen y las tres versiones. Vincular un reporte no fusiona arbitrariamente dos grupos: respeta las restricciones sobre origen y destino. Actualiza la navegación tras una asociación y no pierdas el historial individual.

### Prioridad, derivación y trabajo municipal (RF10–RF13)

- La prioridad utiliza las decisiones de `/incidents/{incidentId}/priority-decisions`, con nivel y justificación. La derivación al departamento (`/incidents/{incidentId}/department`) es distinta de asignar el trabajo. Antes de ofrecer una decisión, comprueba estado, ámbito, validación requerida y restricciones de interés propio.
- La primera derivación exige expediente `PENDING`, prioridad, categoría activa, al menos un validado y revisión completa. La transferencia posterior conserva el expediente y solo está permitida antes de la primera distribución de trabajo según el contrato. La primera asignación congela la prioridad y el departamento incluso si el trabajo se retira o se reabre.
- La coordinación y ADMIN distribuyen el trabajo al técnico o equipo elegible de la unidad mediante las rutas de `assignments`. Solo hay una asignación activa por expediente. Distingue asignación inicial, sustitución y retirada, conserva sus historiales y no permitas asignarse a uno mismo directa o indirectamente cuando esté prohibido.
- La bandeja `/incidents/departmental` corresponde a la coordinación y `/incidents/assigned-to-me` al trabajo activo ejecutable. Aceptar no equivale a iniciar; la aceptación de un equipo habilita a sus miembros vigentes. Inicio exige aceptación, resolución exige ejecución y notas. Usa las rutas de aceptación, terminación y cambios de estado y verifica sus versiones.
- Retirar vuelve a cola departamental; sustituir crea un trabajo sin aceptación y puede devolver a `WORK_ASSIGNED`. Reabrir tras resolución requiere motivo y devuelve a cola; cerrar requiere revisión completa y supervisor distinto del último resolutor, según contrato. `CLOSED` es terminal. Puede resolverse con reportes tardíos pendientes, pero el cierre requiere su revisión. La resolución puede retirar el acceso del técnico inmediatamente: conserva la confirmación recibida y vuelve a su bandeja si deja de ser elegible.
- No asumas que todos los actores con lectura pueden supervisar. Aplica la restricción del reporte propio no rechazado y el ámbito vigente a prioridad, derivación, asignación, supervisión y comunicación pública según cada operación.

### Comentarios y fotografías (RF05, RF13)

- Las comunicaciones municipales pertenecen al expediente. Distingue `PUBLIC` e `INTERNAL`: el titular de un reporte validado recibe las comunicaciones públicas autorizadas desde su asociación; los operadores y coordinadores leen en su ámbito, y el técnico elegible solo publica internas en las condiciones permitidas. No reveles comentarios internos, autoría oculta ni textos que no hayan sido devueltos por la API.
- Las fotos de trabajo pertenecen a la asignación histórica y no al reporte ciudadano. Distingue evidencias propias, vigentes e históricas y sus permisos de lectura, carga y retirada. Las acciones técnicas sobre fotos respetan la aceptación y autoría; la resolución no requiere necesariamente fotografía. No ofrezcas edición o moderación si no hay operación publicada.
- El usuario puede haber perdido acceso después de resolver, retirar, sustituir o finalizar una pertenencia. Revalida el recurso y retira datos privados en lugar de conservarlos desde caché.

### Mapas y activos urbanos (RF08, RF22, RF26)

- Usa `/map/incidents` y `/urban-assets` con sus contratos reales. La incidencia aporta una posición operativa; los marcadores pueden ser aproximados, agrupados o de acceso restringido. No uses información privada para cambiar la ubicación pública ni abras el expediente si el contrato no concede acceso.
- El titular de un reporte validado puede ver la posición operativa exacta sin tener permiso general sobre el expediente. Usa el indicador `canAccessPrivateDetail` para el detalle privado y comprueba el acceso propio por la vía de reporte. Respeta los límites y la atribución de datos cartográficos, los permisos de dispositivo y la procedencia de datos.
- La búsqueda espacial y catálogo de activos están implementados; asociarlos a un expediente, enriquecerlo con fuentes externas, normalizar direcciones o generar contexto agregado siguen sujetos a los pendientes. Mantén alternativas textuales al mapa y no bloquees el alta por enriquecimiento no disponible.

### Auditoría y seguimiento (RF06, RF12, RF18)

- El historial funcional del reporte se consume en Audit Service. Incluye hechos individuales y, después de validar, los hechos comunicables de la asociación vigente. No sustituyas este historial por el registro general ni muestres actores, motivos internos o notas que la proyección omita.
- El usuario autorizado puede consultar el registro general y sus agregados mediante `/audit-events` y `/audit-statistics` (ADMIN/AUDITOR). Conserva filtros, fechas UTC y paginación. Distingue las estadísticas de eventos ingeridos de indicadores de gestión urbana, que todavía no están implementados.
- El historial es eventual. Muestra la decisión confirmada por el dominio aunque todavía no figure en el historial; indica el estado real de la lectura, permite refrescar de forma acotada y no inventes hechos o actualizaciones.

## 5. Límites explícitos

Consulta siempre `docs/pending.md`. A fecha de la refactorización base, la analítica operativa y territorial, informes, IA/RAG, notificaciones de incidencias y asociaciones/contexto externo adicional no conforman una API operativa completa. No los incluyas como funciones reales por estar dibujados o tener YAML de diseño; no generes estadísticas decorativas ni datos estáticos para fingir funcionalidad. El registro estadístico de auditoría sí está disponible dentro de su ámbito. Los datos de demo provienen del seed, no de sustitutos ocultos.

## 6. Verificación del alcance

Antes de dar por terminada una reconstrucción, contrasta una matriz de cobertura (RF y capacidad implementada → rol/ámbito → recorrido/pantalla → operación real → caso de prueba). Incluye casos permitidos, denegados, cambios concurrentes y huecos explícitos. Usa `urbanpulse-frontend-qa` para comprobarlos en el cliente renderizado y documentar las limitaciones sin alterar el alcance.
