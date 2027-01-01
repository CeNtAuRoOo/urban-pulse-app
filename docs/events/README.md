# Contrato de acontecimientos v1 y v2

El dominio escribe acontecimientos v2. Auditoría admite [v1](event-v1.schema.yaml) y [v2](event-v2.schema.yaml), incluidas reentregas de mensajes históricos y pruebas independientes. La [matriz de emisores](producers.md) distingue acciones disponibles y reservadas. [ADR-019](../adr/ADR-019-auditoria-integrada.md) recoge las decisiones. El equipo ha aceptado [DD-009](../design-docs/DD-009-auditoría.md). La señal de invalidación de [ADR-022](../adr/ADR-022-analitica-operativa.md) vive solo en el proceso municipal y se aplica tras el commit. No añade un hecho ni modifica las versiones del contrato de RabbitMQ.

Cada mensaje es JSON UTF-8 de hasta 32.768 bytes. `EventContract` y Bean Validation comprueban también invariantes entre campos. Se rechazan propiedades desconocidas, claves repetidas, tokens adicionales y conversiones implícitas. No se admiten serialización Java ni cabeceras que seleccionen clases. Los límites de texto se miden en puntos de código. Se rechazan NUL y sustitutos Unicode sin pareja. El esquema expresa las restricciones estructurales. La comprobación de bytes, duplicados y relaciones semánticas corresponde al lector.

Los contratos usan JSON Schema 2020-12 en YAML. Los [ejemplos](examples/) son mensajes JSON que consumen tanto el lector Java como las pruebas de contrato. El [recorrido de entrega](../diagrams/auditoria-entrega.mmd) y la [topología de RabbitMQ](../diagrams/auditoria-rabbitmq.mmd) muestran la relación entre el mensaje y su transporte.

## Formato histórico v1

| Campo | Semántica |
| --- | --- |
| id | UUIDv7 canónico minúsculo, variante RFC, generado por el productor. El receptor nunca lo cambia. |
| schemaVersion | Entero 1. Una versión desconocida se aísla en DLQ. |
| source | `urbanpulse-backend`. El emisor sintético utiliza el mismo valor. |
| action / resourceType | Códigos exactos del catálogo. El literal de recurso de invitación es `StaffInvitation`. |
| resourceId | UUID canónico del recurso de este catálogo (columna histórica de hasta 128 caracteres). |
| actorUserId | UUID o ausencia/null para sistema. Sin nombre, email ni roles duplicados. |
| reportId / incidentId | Referencias históricas; nunca conceden autorización. |
| occurredAt | Instante UTC con `Z` y precisión máxima de microsegundos, compatible con BusinessTime. No se infiere del UUID. |
| requestId / summary | Opcionales/null, hasta 128/500 caracteres. No se usan como texto público del historial. |
| details | Objeto de valores string, como el modelo actual. Lista cerrada de campos por acción; sin entidades completas. |
| receivedAt | Solo persistencia/respuesta HTTP, asignado por PostgreSQL al insertar; prohibido en el mensaje. |

Los UUID de referencias son canónicos minúsculos. Los detalles no admiten null, blancos ni más de 2000 puntos Unicode. `version` y `assetId` son cadenas de 1–19 dígitos, coherentes con las versiones textuales actuales y la identidad numérica del catálogo de activos. Los demás campos terminados en `Id` son UUID. Los niveles, estados y roles son enumeraciones cerradas.

## Acciones del registro inicial en v1

La tabla describe la primera entrega. La [matriz v2](producers.md) identifica la cobertura efectiva del backend integrado.

| Acción | Recurso | details obligatorios | details opcionales |
| --- | --- | --- | --- |
| REPORT_CREATED, REPORT_UPDATED | REPORT | version | — |
| REPORT_REVIEWED | REPORT | reviewId, decision, version, status | reason, previousCategoryId, categoryId |
| REPORT_INFORMATION_RESPONDED | REPORT | reviewId, responseId, version, status | — |
| INCIDENT_PRIORITY_CHANGED | INCIDENT | decisionId, priority, version | previousPriority, reason, departmentId |
| ATTACHMENT_CREATED, ATTACHMENT_DELETED | ATTACHMENT | — | — |
| STAFF_INVITATION_CREATED, STAFF_INVITATION_REDEEMED, STAFF_INVITATION_REVOKED | StaffInvitation | role, scope | departmentId |

El contrato de evidencias lleva `reportId` e `incidentId` en el sobre. No se acepta la copia redundante dentro de details. REPORT requiere `resourceId == reportId` e incidentId. INCIDENT requiere `resourceId == incidentId` y reportId ausente/null. ATTACHMENT exige ambas referencias. Invitaciones, usuarios y pertenencias no admiten referencias a reporte/incidencia.

Las decisiones son `VALIDATE → VALIDATED`, `REJECT → REJECTED`, `REQUEST_INFORMATION → AWAITING_INFORMATION`. reason es obligatorio para las dos últimas y está prohibido para VALIDATE. Las respuestas llevan status REPORTED. Invitaciones requieren scope GLOBAL para OPERATOR/ADMIN/AUDITOR y prohíben departmentId; TECHNICIAN/DEPARTMENT_COORDINATOR requieren scope DEPARTMENT y departmentId. CITIZEN no es invitable. El dominio concede AUDITOR mediante invitación global.

## Catálogo reservado en v1

| Acción | Recurso | details obligatorios | Opcionales |
| --- | --- | --- | --- |
| REPORT_REASSOCIATED | REPORT | originIncidentId, destinationIncidentId | reason |
| DEPARTMENT_REFERRED | INCIDENT | toDepartmentId | reason |
| DEPARTMENT_TRANSFERRED | INCIDENT | fromDepartmentId, toDepartmentId | reason |
| INCIDENT_STATUS_CHANGED | INCIDENT | fromStatus, toStatus | causeEventId, reason |
| USER_ACTIVATED | USER | — | — |
| USER_DEACTIVATED | USER | — | reason |
| USER_ROLE_GRANTED, USER_ROLE_REVOKED | USER | role | — |
| DEPARTMENT_MEMBERSHIP_STARTED, DEPARTMENT_MEMBERSHIP_ENDED | DEPARTMENT_MEMBERSHIP | userId, departmentId, role | — |
| URBAN_ASSET_ASSOCIATED, URBAN_ASSET_DISSOCIATED | INCIDENT | assetId | reason solo en retirada |
| TECHNICAL_EVIDENCE_CREATED, TECHNICAL_EVIDENCE_DELETED | TECHNICAL_EVIDENCE | — | — |

El consumidor v1 conserva sus reglas. En v2 se incorporan las transiciones públicas; véase [integración](../architecture.md#entrega-de-eventos).

En REPORT_REASSOCIATED el destino coincide con incidentId y difiere del origen. Se conserva reportId y ambas incidencias aunque se elimine el origen. `incidentId` en la API filtra tanto la columna principal/destino como `details.originIncidentId`; `reportId` mantiene la trazabilidad completa del reporte. No hay FK a dominio. Las evidencias técnicas requieren incidentId y no reportId. Los roles de pertenencia son solo TECHNICIAN/DEPARTMENT_COORDINATOR; los cambios globales solo CITIZEN/OPERATOR/ADMIN/AUDITOR.

Un cambio operativo causado por una derivación puede referenciar `causeEventId`. La proyección vigente publica únicamente la derivación/transferencia y excluye todos los INCIDENT_STATUS_CHANGED, evitando duplicar el hecho compuesto. Ampliar esta lista requiere una revisión de contrato, seguridad y pruebas.

## Entrega, reintentos y cuarentena

Para investigar una entrega, cruza el `id` del hecho con `eventId` en los [registros JSON](../observability.md#seguir-una-petición-y-su-evento). Las reservas y confirmaciones de transporte pueden repetirse con el mismo UUID. La correlación HTTP y la agrupación de hechos persistida obedecen a ciclos distintos. Los [indicadores](../observability.md#entrega-de-eventos) no añaden campos a los mensajes ni sustituyen la comprobación del registro de destino.

El exchange directo `urbanpulse.audit` entrega a las colas quorum `urbanpulse.audit.v1` y `urbanpulse.audit.v2` por su clave de versión. Cada cola tiene dos consumidores y `prefetch` de uno. El lector compara el UUID y el contenido antes de confirmar una entrega repetida. Confirma la recepción después del commit local.

Los fallos de persistencia permiten cuatro intentos en total con esperas de 1, 2 y 4 segundos. Un cuerpo inválido, una versión incompatible con la cola o un UUID reutilizado con otro contenido van directamente a cuarentena. El exchange `urbanpulse.audit.dlx` enruta `audit.failed` a `urbanpulse.audit.dlq`. Las colas de entrada limitan las reentregas a 20. La cuarentena carece de TTL y de purga automática. Consulta la [recuperación controlada](../operations.md#cuarentena-y-reenvío-controlado) antes de intervenir.

## Duplicados y compatibilidad

La PK y `INSERT … ON CONFLICT DO NOTHING` serializan la disputa por el UUID. En READ COMMITTED, la lectura posterior ve la fila ganadora ya confirmada. Se comparan todos los campos de negocio deserializados: instantes exactos, UUID, strings y mapa sin depender del orden de claves. No se compara receivedAt ni ninguna cabecera AMQP. Omisión y null de opcionales son equivalentes; espacios dentro de strings y cambios en summary/requestId son distintos. No se utiliza solo un hash, por lo que no se depende de colisiones de resumen criptográfico. Diferencia de contenido significa EVENT_ID_CONFLICT y DLQ, nunca UPDATE.

v1 es cerrado. Cambiar significado, campos, acciones o nulabilidad requiere una versión nueva y pruebas de compatibilidad. Primero se despliega soporte del consumidor; después el productor cambia de routing key/version. Los mensajes v2 no se reinterpretan como v1. No se revalida el estado de negocio ni se exige orden de llegada. Un evento correctivo necesita otro UUID y una acción acordada; nunca se modifica un evento almacenado.

## Privacidad y ejemplos

Las listas cerradas excluyen contraseñas, tokens, códigos, HMAC, emails y rutas de almacenamiento. Un esquema no puede detectar un secreto escrito dentro de un motivo libre: el productor autorizado es responsable de sanear esos textos. Los logs del consumidor contienen UUID, resultado, intento y código de fallo, no el cuerpo. La DLQ conserva el original para recuperación y requiere acceso operativo restringido; no es una API ciudadana.

Ejemplos válidos: [alta](examples/report-created.json), [reasociación](examples/reassociation.json). Inválidos: [versión desconocida](examples/invalid-version.json), [campo sensible](examples/invalid-sensitive-field.json). Duplicar el alta exacta debe conservar una fila; cambiar su version manteniendo el UUID debe producir conflicto.

## Publicación v2

Cada cuerpo v2 (máximo 32 768 bytes UTF-8) incluye UUIDv7 de evento, schemaVersion 2, source urbanpulse-backend, acción, tipo e identificador del recurso, occurredAt UTC de precisión máxima microsegundos, requestId UUID de correlación y details cerrado por acción. Actor y referencias siguen el [inventario](producers.md). No se proporciona summary. Solo la revisión de rechazo o petición de información incluye el motivo público. La identidad del técnico no forma parte del DTO funcional.

La clave `audit.v2` dirige a `urbanpulse.audit.v2`. La versión de la cola debe coincidir con la del cuerpo. La DLQ es común. Una [reproducción](../operations.md#cuarentena-y-reenvío-controlado) conserva los bytes y la versión original. `EventContract` comprueba, entre otras condiciones, equipo o episodio técnico en exclusiva, coherencia de decisión y estado y destino de reasociación.

`INCIDENT_STATUS_CHANGED` admite estos nueve pares en v2. No se exige que el servicio reconstruya la historia previa ni que los mensajes lleguen en orden. Los cambios desde `PENDING` y `RESOLVED` no llevan `assignmentId`. Aceptar el trabajo o sustituirlo sin cambio de estado no genera una transición.

| Estado de partida | Destinos admitidos |
| --- | --- |
| `PENDING` | `ASSIGNED_TO_DEPARTMENT` |
| `ASSIGNED_TO_DEPARTMENT` | `WORK_ASSIGNED` |
| `WORK_ASSIGNED` | `IN_PROGRESS`, `ASSIGNED_TO_DEPARTMENT` |
| `IN_PROGRESS` | `WORK_ASSIGNED`, `ASSIGNED_TO_DEPARTMENT`, `RESOLVED` |
| `RESOLVED` | `ASSIGNED_TO_DEPARTMENT`, `CLOSED` |

En v2 los parches de catálogo pueden indicar cambios efectivos mediante nameChanged, descriptionChanged y, en departamentos y equipos, codeChanged. Solo se incluye el indicador cuando vale la cadena true. Su ausencia en mensajes anteriores no permite deducir qué campo cambió. Se conserva la compatibilidad de lectura.

## Mantenimiento y lectura compatible

La fuente Java de mensajería reside en [auditoría](../../audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/). Al modificarla, generar ambos esquemas y sincronizar las cuatro clases `AuditMessage`, `EventContract`, `EventRulesV2` e `InvalidEventException`. El productor se compila aparte. Desde la raíz ejecuta `./scripts/events.ps1 -Generate`. Revisa el diff, comprueba la sincronización con `./scripts/events.ps1 -Check` y ejecuta las [pruebas de esquemas y contratos](../../backend/README.md#2-contratos-y-herramientas).

Preservar todos los cuerpos v1 válidos y la ausencia de marcadores de catálogo en v2 previos. Los lectores antiguos pueden rechazar claves nuevas aunque sean opcionales. Comprobar la capacidad declarada `v2-catalog-changes` en cada imagen de lector con `check-images.mjs` y actualizar primero los consumidores. Una etiqueta no acredita por sí sola el contenido del ejecutable. Ejecutar el ensayo con imágenes antes de habilitar emisores y considerar los mensajes de Outbox, ambas colas y la cuarentena al evaluar cualquier retirada de soporte.
