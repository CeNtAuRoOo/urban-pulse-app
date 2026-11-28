## Título

ADR-010: Ciclo de vida de incidencias y separación de asignaciones

## Estado

Aceptado. Revisión, información, prioridad y derivación implementadas. La distribución y ejecución del trabajo corresponden a fases posteriores.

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

ReportStatus distingue REPORTED, AWAITING_INFORMATION, VALIDATED y REJECTED. La revisión de un reporte conserva el estado operativo del expediente. IncidentStatus comienza en PENDING y pasa a ASSIGNED_TO_DEPARTMENT en la primera derivación. Reserva WORK_ASSIGNED, IN_PROGRESS, RESOLVED y CLOSED para el trabajo posterior.

- La derivación inicial requiere prioridad, algún reporte validado y ningún reporte pendiente de decisión. Cada derivación o transferencia efectiva se registra en DepartmentReferral. La integración con el futuro servicio de auditoría está pendiente.
- En el diseño de trabajo posterior, un coordinador autorizado designará un **equipo o técnico individual**. Se creará una `Assignment` y la incidencia pasará a `WORK_ASSIGNED`. En una asignación de trabajo válida hay **exactamente uno** de `team` o `technician`; equipo y técnico deben corresponder al departamento responsable.
- `Assignment` guarda actor, motivo, asignación, aceptación (`acceptedBy`, `acceptedAt`) y fin (`endedAt`). Se conserva el historial; solo puede existir **una asignación activa por incidencia**. La aceptación no equivale automáticamente a `IN_PROGRESS`.
- `ReportStatusChange` conserva cada transición de revisión. El historial operativo de derivaciones y el de asignaciones de trabajo pertenecen a la incidencia.
- La transferencia de departamento exige ASSIGNED_TO_DEPARTMENT. Conserva estado, prioridad y categoría y registra el cambio en DepartmentReferral. La distribución del trabajo cierra la posibilidad de transferir y repriorizar.
- La confirmación humana reasocia el reporte al expediente elegido y conserva su identidad, evidencias e historial. Está aprobada y pendiente la auditoría general de reasociación, derivación y transferencia.
- `PriorityDecision` registra `LOW`, `MEDIUM`, `HIGH`, `CRITICAL` y su justificación; `ReportReview` registra las decisiones de validación, rechazo o solicitud de información.

## Consecuencias

La primera derivación queda fechada en el historial operativo. Las transferencias conservan origen, destino, actor y motivo en su decisión departamental. En la fase de trabajo, Assignment permitirá medir distribución, aceptación y fin.

**Costes:** se necesita lógica transaccional para la consistencia entre `Incident.status`, `StatusChange` y `Assignment`; restricciones sobre asignaciones simultáneas y comprobaciones de permisos por departamento.

[Referencia relacionada](../design-docs/DD-002-expediente.md).
