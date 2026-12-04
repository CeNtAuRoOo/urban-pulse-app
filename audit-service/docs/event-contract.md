# Contrato de acontecimientos v1

Estado: decisión de implementación de la primera entrega de DD-009, pendiente de validación del equipo. No acredita publicación desde el backend.

La referencia estructural es [event-v1.schema.json](event-v1.schema.json); este documento completa sus invariantes entre campos. El consumidor aplica ambas mediante `EventContract` y Bean Validation. El esquema se reproduce con `node audit-service/scripts/generate-event-schema.mjs` desde la raíz y se verifica con `--check`. Es JSON UTF-8 de hasta 32768 bytes; se rechazan propiedades desconocidas, claves repetidas, tokens adicionales y conversiones implícitas. No se admiten serialización Java ni cabeceras que seleccionen clases.

| Campo | Semántica |
| --- | --- |
| id | UUIDv7 canónico minúsculo, variante RFC, generado por el productor. El receptor nunca lo cambia. |
| schemaVersion | Entero 1. Una versión desconocida se aísla en DLQ. |
| source | `urbanpulse-backend`. El publicador sintético representa al futuro productor usando este mismo valor. |
| action / resourceType | Códigos exactos del catálogo. Se conserva `StaffInvitation` por compatibilidad con el módulo actual. |
| resourceId | UUID canónico del recurso de este catálogo (columna histórica de hasta 128 caracteres). |
| actorUserId | UUID o ausencia/null para sistema. Sin nombre, email ni roles duplicados. |
| reportId / incidentId | Referencias históricas; nunca conceden autorización. |
| occurredAt | Instante UTC con `Z` y precisión máxima de microsegundos, compatible con BusinessTime. No se infiere del UUID. |
| requestId / summary | Opcionales/null, hasta 128/500 caracteres. No se usan como texto público del historial. |
| details | Objeto de valores string, como el modelo actual. Lista cerrada de campos por acción; sin entidades completas. |
| receivedAt | Solo persistencia/respuesta HTTP, asignado por PostgreSQL al insertar; prohibido en el mensaje. |

Los UUID de referencias son canónicos minúsculos. Los detalles no admiten null, blancos ni más de 2000 puntos Unicode. `version` y `assetId` son cadenas de 1–19 dígitos, coherentes con las versiones textuales actuales y la identidad numérica del catálogo de activos. Los demás campos terminados en `Id` son UUID. Los niveles, estados y roles son enumeraciones cerradas.

## Catálogo que ya registra el backend

La columna “actual” significa que existe auditoría local en el monolito; **ninguna de estas acciones se publica todavía en RabbitMQ**.

| Acción | Recurso | details obligatorios | details opcionales |
| --- | --- | --- | --- |
| REPORT_CREATED, REPORT_UPDATED | REPORT | version | — |
| REPORT_REVIEWED | REPORT | reviewId, decision, version, status | reason, previousCategoryId, categoryId |
| REPORT_INFORMATION_RESPONDED | REPORT | reviewId, responseId, version, status | — |
| INCIDENT_PRIORITY_CHANGED | INCIDENT | decisionId, priority, version | previousPriority, reason, departmentId |
| ATTACHMENT_CREATED, ATTACHMENT_DELETED | ATTACHMENT | — | — |
| STAFF_INVITATION_CREATED, STAFF_INVITATION_REDEEMED, STAFF_INVITATION_REVOKED | StaffInvitation | role, scope | departmentId |

En evidencias se promueve el actual `details.reportId` a la referencia común `reportId`; el futuro productor deberá incluir también `incidentId`. No se acepta la copia redundante dentro de details. REPORT requiere `resourceId == reportId` e incidentId. INCIDENT requiere `resourceId == incidentId` y reportId ausente/null. ATTACHMENT exige ambas referencias. Invitaciones, usuarios y pertenencias no admiten referencias a reporte/incidencia.

Las decisiones son `VALIDATE → VALIDATED`, `REJECT → REJECTED`, `REQUEST_INFORMATION → AWAITING_INFORMATION`. reason es obligatorio para las dos últimas y está prohibido para VALIDATE. Las respuestas llevan status REPORTED. Invitaciones requieren scope GLOBAL para OPERATOR/ADMIN/AUDITOR y prohíben departmentId; TECHNICIAN/DEPARTMENT_COORDINATOR requieren scope DEPARTMENT y departmentId. CITIZEN no es invitable. AUDITOR solo se prepara en el contrato y fixtures.

## Catálogo preparado para integración futura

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

El backend conserva hechos de reasociación, derivación, asignación, ejecución, supervisión, comentarios y evidencias técnicas. Su publicación sigue pendiente. El [inventario municipal](../../docs/pending.md#integración-municipal-de-auditoría) recoge las referencias y los datos de correlación previstos. El consumidor v1 acepta exclusivamente las acciones y los campos del esquema actual. La proyección externa del historial se limita a los hechos del reporte, la prioridad y las decisiones departamentales. Las transiciones de trabajo se consultan en el historial local.

En REPORT_REASSOCIATED el destino coincide con incidentId y difiere del origen. Se conserva reportId y ambas incidencias aunque se elimine el origen. `incidentId` en la API filtra tanto la columna principal/destino como `details.originIncidentId`; `reportId` mantiene la trazabilidad completa del reporte. No hay FK a dominio. Las evidencias técnicas requieren incidentId y no reportId. Los roles de pertenencia son solo TECHNICIAN/DEPARTMENT_COORDINATOR; los cambios globales solo CITIZEN/OPERATOR/ADMIN/AUDITOR.

Un cambio operativo causado por una derivación puede referenciar `causeEventId`. La proyección vigente publica únicamente la derivación/transferencia y excluye todos los INCIDENT_STATUS_CHANGED, evitando duplicar el hecho compuesto. Ampliar esta lista requiere una revisión de contrato, seguridad y pruebas.

## Duplicados y compatibilidad

La PK y `INSERT … ON CONFLICT DO NOTHING` serializan la disputa por el UUID. En READ COMMITTED, la lectura posterior ve la fila ganadora ya confirmada. Se comparan todos los campos de negocio deserializados: instantes exactos, UUID, strings y mapa sin depender del orden de claves. No se compara receivedAt ni ninguna cabecera AMQP. Omisión y null de opcionales son equivalentes; espacios dentro de strings y cambios en summary/requestId son distintos. No se utiliza solo un hash, por lo que no se depende de colisiones de resumen criptográfico. Diferencia de contenido significa EVENT_ID_CONFLICT y DLQ, nunca UPDATE.

v1 es cerrado. Cambiar significado, campos, acciones o nulabilidad requiere una versión nueva y pruebas de compatibilidad. Primero se despliega soporte del consumidor; después el productor cambia de routing key/version. Los mensajes v2 no se reinterpretan como v1. No se revalida el estado de negocio ni se exige orden de llegada. Un evento correctivo necesita otro UUID y una acción acordada; nunca se modifica un evento almacenado.

## Privacidad y ejemplos

Las listas cerradas excluyen contraseñas, tokens, códigos, HMAC, emails y rutas de almacenamiento. Un esquema no puede detectar un secreto escrito dentro de un motivo libre: el productor autorizado es responsable de sanear esos textos. Los logs del consumidor contienen UUID, resultado, intento y código de fallo, no el cuerpo. La DLQ conserva el original para recuperación y requiere acceso operativo restringido; no es una API ciudadana.

Ejemplos válidos: [alta](examples/report-created.json), [reasociación](examples/reassociation.json). Inválidos: [versión desconocida](examples/invalid-version.json), [campo sensible](examples/invalid-sensitive-field.json). Duplicar el alta exacta debe conservar una fila; cambiar su version manteniendo el UUID debe producir conflicto.
