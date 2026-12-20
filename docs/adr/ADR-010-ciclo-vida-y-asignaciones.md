## Título

ADR-010: Ciclo de vida de incidencias y separación de asignaciones

## Estado

Aceptado. Revisión, información, prioridad y derivación implementadas. Distribución, ejecución, reapertura y cierre implementados.

## Fecha

2026-10-18

## Ámbito

Incidencias, tramitación municipal, auditoría

## Contexto

El enunciado utiliza `ASSIGNED` e introduce `Assignment` como vínculo temporal con departamento, equipo o técnico. Para el flujo municipal acordado, es útil distinguir la **derivación a un departamento** (operador central) de la **asignación del trabajo concreto** (coordinador departamental). No son el mismo evento ni deben modelarse como dos `Assignment` ordinarias.

## Opciones consideradas

1. Un único estado `ASSIGNED` y dos registros consecutivos de `Assignment`, uno para departamento y otro para equipo/técnico.
2. Dos fases de estado y `Assignment` solo para trabajo concreto (elegida).
3. Utilizar exclusivamente `StatusChange` como historial de destinatarios (descartada porque hay reasignaciones sin cambio de estado).

## Decisión

ReportStatus distingue REPORTED, AWAITING_INFORMATION, VALIDATED y REJECTED. La revisión de un reporte conserva el estado operativo del expediente. IncidentStatus comienza en PENDING y pasa a ASSIGNED_TO_DEPARTMENT en la primera derivación. El trabajo continúa en WORK_ASSIGNED, IN_PROGRESS, RESOLVED y CLOSED.

- La derivación inicial requiere prioridad, algún reporte validado y ningún reporte pendiente de decisión. Cada derivación o transferencia efectiva se registra en DepartmentReferral. La misma transacción guarda los hechos correspondientes en Outbox.
- ADMIN o coordinación vigente asigna un equipo o un episodio técnico de la unidad responsable. La petición individual identifica al usuario y el servidor resuelve su episodio. Se prohíbe asignarse directamente o mediante el equipo propio y supervisar un expediente con un reporte propio no rechazado.
- `Assignment` guarda actor, motivo, asignación, aceptación (`acceptedBy`, `acceptedAt`) y fin (`endedAt`). Se conserva el historial; solo puede existir **una asignación activa por incidencia**. La aceptación no equivale automáticamente a `IN_PROGRESS`.
- `ReportStatusChange` conserva cada transición de revisión. El historial operativo de derivaciones y el de asignaciones de trabajo pertenecen a la incidencia.
- La transferencia de departamento exige ASSIGNED_TO_DEPARTMENT. Conserva estado, prioridad y categoría y registra el cambio en DepartmentReferral. La distribución del trabajo cierra la posibilidad de transferir y repriorizar.
- La confirmación humana reasocia el reporte al expediente elegido y conserva su identidad, evidencias e historial. La reasociación registra las dos referencias históricas. Se archiva el origen vacío cuando conserva relaciones operativas, por ejemplo un comentario interno. Si solo hubo alta, se elimina el origen y se conserva la trazabilidad del traslado.
- `PriorityDecision` registra `LOW`, `MEDIUM`, `HIGH`, `CRITICAL` y su justificación; `ReportReview` registra las decisiones de validación, rechazo o solicitud de información.

La aceptación habilita a todo el equipo vigente. El primer aceptante queda identificado aunque después salga. El técnico puede colaborar internamente antes de aceptar. Iniciar exige aceptación y resolver exige ejecución y notas. Un tercero puede asignar al informante que tenga competencia técnica.

Reasignar finaliza el trabajo y crea otro sin aceptación. Si se estaba ejecutando vuelve a WORK_ASSIGNED. Retirar devuelve a la cola departamental. Ambas operaciones conservan el historial y la congelación de prioridad y departamento. Solo se registra una transición si cambia el estado.

Se permite resolver con reportes tardíos pendientes. La reapertura motivada limpia resolvedAt y devuelve a la cola. El cierre exige motivo, ausencia de pendientes y un supervisor distinto del último resolutor. CLOSED es terminal. La primera resolución se obtiene del historial y la última vigente queda en el expediente.

La distribución individual se fecha después del alta del episodio técnico. Para distribuir a un equipo basta con que exista un miembro elegible. Cada actuación técnica posterior respeta las altas del ejecutor que la realiza, aunque otra persona haya aceptado el trabajo. Las fechas también tienen en cuenta la cuenta, el departamento y la última edición del equipo para cubrir las reactivaciones.

La baja de una adscripción abierta tiene en cuenta el trabajo del equipo que coincide con ese episodio. Los comentarios pertenecen al expediente, por lo que se toma como límite la última actividad durante la asignación. Si continúa el trabajo, la baja respeta también el alta de un relevo elegible. Al terminar el episodio departamental se conservan las fechas de sus adscripciones ya cerradas. Para la retirada urgente se bloquean primero los expedientes en orden UUID y después se releen los hechos. La cuenta, los trabajos retirados y sus transiciones comparten fecha y transacción.

## Consecuencias

La primera derivación queda fechada en el historial operativo. Las transferencias conservan origen, destino, actor y motivo en su decisión departamental. Assignment permite medir distribución, aceptación y fin.

**Costes:** se necesita lógica transaccional para la consistencia entre `Incident.status`, `IncidentStatusChange` y `Assignment`; restricciones sobre asignaciones simultáneas y comprobaciones de permisos por departamento.

[Referencia relacionada](../design-docs/DD-002-expediente.md).

## Evolución de la auditoría

La integración prevista para reasociaciones, derivaciones y transferencias está implementada mediante la [Outbox y el registro independiente](ADR-019-auditoria-integrada.md). El historial funcional se lee en auditoría y puede ir por detrás del detalle municipal. Usa la asociación vigente y su inicio inclusivo. La decisión de archivo depende exclusivamente de las [relaciones locales](../design-docs/DD-002-expediente.md#escrituras-y-precondiciones).
