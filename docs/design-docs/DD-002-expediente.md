# DD-002 — Concurrencia e historial de un expediente

## Reportes y clasificación

El alta persiste una incidencia PENDING, un reporte REPORTED y `REPORT_CREATED` en la misma transacción. Dos avisos inicialmente similares abren expedientes distintos. El expediente tiene identidad y ubicación propias incluso si su primer reporte cambia o se rechaza. La categoría sugerida se corrige desde el formulario mientras el reporte inicial sea el único miembro y siga en REPORTED. La primera validación exige `categoryId`, `expectedReportVersion` y `expectedIncidentVersion`. Las posteriores exigen únicamente la versión del reporte y conservan la clasificación, incluso si ha dejado de estar activa.

## Escrituras y precondiciones

Las decisiones bloquean cuenta → expediente → reporte → categoría. La escritura por ID de reporte obtiene primero el ID escalar del padre y comprueba de nuevo la asociación tras bloquear el hijo. El bloqueo del actor serializa la revocación con la escritura. Las lecturas relacionadas utilizan una instantánea REPEATABLE READ. La reasociación bloquea ambos expedientes en orden UUID de PostgreSQL antes de bloquear sus reportes.

La FK de archivo conserva el destino y V1 comprueba la cadena bajo bloqueo para rechazar ciclos. El traslado admite un único reporte desde un origen PENDING. Se conserva el origen vacío cuando tiene decisiones de prioridad, derivaciones, cambios operativos de estado, comentarios, asignaciones o referencias desde otros archivos. En los demás casos se elimina después de persistir la nueva FK. Por ejemplo, el alta sola permite eliminarlo y un comentario INTERNAL obliga a archivarlo. `IncidentRepository.needsArchive` solo consulta relaciones locales. La orden conserva `REPORT_REASSOCIATED` con origen y destino en la Outbox en ambos casos y añade `INCIDENT_ARCHIVED` cuando corresponde. No realiza una consulta remota.

Cada agregado tiene su propia versión JPA. El cambio de revisión invalida también la decisión operativa observada previamente. El contenido corregido afecta al reporte y una clasificación efectiva afecta al expediente. La ETag del detalle incorpora su proyección autorizada completa, incluidos los datos comunes visibles. El formulario de clasificación inicial incluye la versión del padre. La ausencia de If-Match produce 428 y la representación obsoleta, 412. Las decisiones con una versión numérica obsoleta devuelven 409. Una corrección sin cambios conserva las versiones, las fechas y el historial. La respuesta a una reasociación no entrega un validador del detalle. El cliente obtiene su ETag al volver a leer el reporte.

## Historial y acceso

Cada revisión, respuesta, transición individual y decisión de prioridad se confirma junto con su hecho en la Outbox. El historial funcional se lee exclusivamente en [auditoría](../api/README.md#historial-y-registro-general), por cursor y en orden ascendente de instante y UUID. Puede faltar un hecho recién confirmado. Incluye los hechos propios y, para un validado, los comunicables de la asociación vigente desde `associatedAt` inclusive. El resultado público identifica al Ayuntamiento y reserva los actores municipales y las justificaciones internas para gestión. El detalle del reporte y los historiales internos de tramitación siguen siendo municipales.

Las fotografías del reporte se congelan al validarlo o rechazarlo. Una solicitud de información permite seguir aportándolas. Su alta o baja no incrementa la versión del reporte, por lo que la validación no acredita el conjunto exacto de fotos que vio el revisor.

Los eventos propios referencian el UUID del reporte. La prioridad y las derivaciones referencian al expediente. El [catálogo del productor](../events/producers.md) distingue referencias, actores y correlación. Las exportaciones municipales siguen en estudio.

[Modelo de dominio](../domain-model.md) · [Evidencias](DD-003-evidencias.md) · [Mapa provincial](DD-004-territorio.md) · [Contrato de Tramitación](../api/backend/paths/tramitacion.yaml).

## Candidatos y decisión humana

La búsqueda considera la ubicación operativa y la del reporte de origen. En cada destino compara su observación operativa y las de sus reportes no rechazados. PostGIS preselecciona a 251 m mediante índices GiST de geografía. SQL conserva las parejas cuya distancia Haversine con radio terrestre de 6.371.000 m es como máximo 250 m. La diferencia temporal absoluta deja de aportar puntuación a las 72 horas. El respaldo cuenta reportes no rechazados y satura a diez. Con dos categorías conocidas, distancia, tiempo, coincidencia y respaldo pesan 54 %, 27 %, 9 % y 10 %. Si falta una categoría, los pesos son 60 %, 30 % y 10 % para distancia, tiempo y respaldo.

Cada incidencia aporta la pareja de mayor puntuación. El orden final es puntuación descendente y UUID ascendente, con veinte sugerencias como máximo. La puntuación expresa similitud heurística. El operador puede elegir cualquier destino elegible. La confirmación exige las tres versiones y el identificador del origen observado. Un cambio concurrente del padre obliga a releer el reporte.

## Derivación y ámbito vigente

La primera entrega exige PENDING, prioridad, clasificación activa, al menos un validado y revisión completada. Guarda la decisión departamental y la transición inicial. Antes del primer trabajo, una transferencia conserva estado, categoría y prioridad y admite reportes tardíos pendientes. La misma asignación con versión vigente y motivo válido conserva fecha, versión e historial. Desde la derivación y hasta la primera asignación de trabajo, la coordinación vigente o ADMIN pueden revisar la prioridad. Cada decisión guarda el departamento responsable en ese instante.

La escritura bloquea al actor, la incidencia, la categoría cuando corresponde y el departamento de destino. La desactivación bloquea ese departamento y consulta si conserva expedientes distintos de CLOSED. El bloqueo común serializa su entrada con la baja. La terminación de una pertenencia usa el mismo bloqueo de cuenta que la decisión de prioridad.

En la bandeja departamental, el filtro de pertenencia se aplica antes de paginar. Los detalles de reporte se limitan a validados ajenos, con identidad del titular redactada. La titularidad mantiene el acceso individual en cualquier estado. El historial público de un validado muestra departamento y fecha desde su incorporación al expediente actual. El historial interno conserva actor, motivo y categorías anterior y efectiva.

## Cronología de cambios concurrentes

La operación toma una lectura del reloj UTC y la trunca a microsegundos. Con los agregados bloqueados, elige el mayor entre esa lectura y el primer microsegundo posterior a cada fecha relevante. La corrección individual considera la modificación y la asociación del reporte y la fecha del expediente. Si cambia la categoría común, o se registra una revisión o respuesta, se consulta también la última actividad del expediente. El traslado incluye la última actividad de ambos expedientes, con los comentarios y las evidencias del trabajo vigente. [Orden temporal y concurrencia](../adr/ADR-014-incidencias-concurrencia-historial.md). La escritura y sus hechos de historial comparten el instante elegido. Un cambio individual de texto o coordenadas deja intacta la ubicación y la versión del expediente. El cambio exclusivo de categoría modifica únicamente el expediente y registra el hecho público a esa hora. Una petición sin cambios conserva fechas, versiones, ETag y auditoría.

## Ejecución y seguimiento

La asignación vincula el expediente con el episodio técnico o el equipo de la misma unidad. Las órdenes utilizan la versión del expediente y, sobre trabajo vigente, la asignación observada. El índice parcial impide dos activas. La transacción que bloquea el padre garantiza que exista una en WORK_ASSIGNED e IN_PROGRESS y que termine al retirar, sustituir o resolver. Una reasignación desde ejecución vuelve a WORK_ASSIGNED. La aceptación es un dato de la asignación y habilita al equipo vigente. [Ciclo y separación de funciones](../adr/ADR-010-ciclo-vida-y-asignaciones.md).

En auditoría, `EventRepository` obtiene los hechos y `HistoryProjection` proyecta la información autorizada. La primera derivación se toma de la decisión departamental. Desde `associatedAt` inclusive, el titular validado recibe el nivel de prioridad y los estados comunicables. Una retirada indica vuelta a cola y una reapertura se identifica como REOPENED. El seguimiento omite la aceptación, los cambios de responsable sin transición, las notas y los identificadores del personal. Las comunicaciones PUBLIC se consultan aparte. Un comentario INTERNAL en PENDING obliga a archivar el origen si se mueve su único reporte. El destino conserva su propia conversación.

El primer instante de resolución se obtiene del historial de transiciones a RESOLVED. La fecha vigente se borra al reabrir. El cierre exige la última resolución vigente, otro responsable y la revisión completa de los reportes tardíos.

## Nota de implementación de auditoría · 15/12/2026

El historial por reportId se consulta en Audit Service. El detalle se obtiene del backend sin esperar al historial. Se conservan las decisiones de dominio, el corte inclusivo por associatedAt y las reglas de visibilidad. Tras verificar la equivalencia se retiró la ruta del backend. [Decisiones de integración](../operations.md) · [Pruebas](../testing.md#integración-del-15122026).
