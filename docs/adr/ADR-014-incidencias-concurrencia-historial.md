## Título

ADR-014: Corrección de reportes, concurrencia e historial autorizado

## Estado

Aceptado. Actualizado al separar Report e Incident.

## Fecha

2026-11-05

## Ámbito

API `/api/v1/reports` y `/api/v1/incidents`, persistencia municipal y consulta de auditoría delegada

## Contexto

Una corrección puede partir de un detalle desactualizado mientras otro usuario modifica el mismo aviso. Es necesario impedir actualizaciones perdidas, mantener trazabilidad atómica y proteger la existencia de reportes ajenos. La revisión del reporte y la ejecución municipal pueden avanzar de forma independiente.

## Opciones consideradas

Se descarta aceptar PATCH sin precondición: @Version por sí sola detectaría algunas carreras durante la transacción, pero no un cliente que corrigiese un detalle antiguo después de otro commit. Serializar la fila con bloqueo pesimista tampoco identifica ese caso. Se adopta precondición HTTP junto a bloqueo optimista JPA.

## Decisión vigente

Report e Incident tienen versiones JPA independientes. El alta, el detalle y la corrección de Report devuelven una ETag fuerte con el SHA-256 del JSON efectivo del titular o del personal. Incluye las relaciones visibles y la versión del padre cuando el formulario admite una modificación de la categoría común. El cliente conserva la etiqueta, incluidos los delimitadores. GET puede devolver 304 tras autorizar y comparar If-None-Match. El PUT de reasociación emplea sus tres versiones numéricas y no emite la ETag de otro recurso. Las fechas se truncan a microsegundos al persistirlas.

PATCH exige una única `If-Match`. La ausencia produce 428, el formato inválido 400 y la obsolescencia 412. Las decisiones de revisión y prioridad usan las versiones numéricas de los agregados que modifican. Un cambio de revisión incrementa también la versión del expediente. Las evidencias conservan su propia política de concurrencia. [Precondiciones HTTP](https://www.rfc-editor.org/rfc/rfc9110.html#name-etag).

La reasociación contrasta la FK actual con el origen observado. Bloquea ambos expedientes en orden UUID, después el reporte, y comprueba las tres versiones. El archivo conserva las decisiones del origen. Las transferencias y derivaciones se registran en DepartmentReferral y el seguimiento del Report aplica el límite inclusivo associatedAt.

Para ordenar dos escrituras con el reloj detenido o atrasado se usa precisión PostgreSQL de microsegundos y las fechas de los agregados bloqueados. El hecho se registra al mismo instante que la modificación efectiva. La categoría común pertenece a Incident: cambiar únicamente la categoría actualiza su versión y la ETag de la proyección del reporte. Report conserva su versión individual, su fecha de modificación y su fecha de asociación.

Cada orden de trabajo contrasta expectedIncidentVersion tras autorizar y bloquear. Si afecta a una asignación vigente, se identifica la observada. Una versión obsoleta devuelve 409. Aceptar incrementa la versión incluso sin transición. Los comentarios y las fotografías tienen identidad y fecha propias y conservan la versión del expediente. La prioridad, la derivación y las escrituras que modifican el expediente consultan bajo bloqueo su última actividad, incluidas las publicaciones y las altas y bajas de fotografías del trabajo vigente. La reasociación consulta ambos expedientes. Si retrocede el reloj, la retirada sigue siendo posterior a la última evidencia y la incorporación de un reporte sigue siendo posterior a los avisos ya publicados.

## Consecuencias

La transacción bloquea la cuenta, el expediente y el reporte antes de comprobar la precondición. Una corrección efectiva registra `REPORT_UPDATED` y el alta registra `REPORT_CREATED`. Una petición sin cambios conserva fecha, versión e historial. El seguimiento ciudadano incluye solo hechos autorizados del reporte y, tras la validación, del expediente actual desde su incorporación. [Protocolo de concurrencia y auditoría](../design-docs/DD-002-expediente.md).

## Nota de implementación de auditoría · 15/12/2026

El productor usa el instante efectivo del hecho y la transacción existente. La proyección de auditoría es eventual; no sustituye los bloqueos, versiones ni decisiones locales. [Decisiones de integración](ADR-019-auditoria-integrada.md) · [Pruebas](../testing.md#integración-del-15122026).
