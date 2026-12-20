# Cobertura de productores de auditoría

La tabla relaciona el [contrato de eventos](README.md) con los métodos municipales que registran hechos y con las pruebas que los cubren.

La [regla v2](../../audit-service/src/main/java/es/grupo18/urbanpulse/audit/messaging/EventRulesV2.java) admite 37 acciones. Hay 36 con emisor. El estado **V** identifica una comprobación directa representativa de Outbox, proyección o entrega; **I** identifica un emisor ejecutado por pruebas de dominio sin demostrar todas sus variantes y campos; **P** indica que falta la operación. No se presupone que todo hecho recorra RabbitMQ en cada prueba.

Cada fila tiene UUIDv7 propio, recurso por UUID, actor de la orden, fecha efectiva UTC y **la misma correlación requestId para todos los efectos de la transacción**. R = reporte, I = incidencia; v = versión resultante. El actor se pasa explícitamente desde el contexto vigente y se revalida en las escrituras. Un alta interna de sistema admite actor nulo. La correlación de la transacción es distinta de la traza HTTP. La columna pública es el tipo de historial, no la autorización: los hechos de incidencia se limitan a reportes validados, asociación vigente y fecha inclusiva. — significa solo registro general. No se copian códigos, correos, credenciales, claves de objeto, texto de comentarios ni notas internas.

Pruebas: P3 = ProcessingPostgresIT, E = [ensayo HTTP adicional](../testing.md#productores-por-http), H = AuditServiceIT.matchesLegacyHistoryFromRealOperations, A = AuditOutboxPostgresIT, R = ReportPostgresIT, S = StaffInvitationPostgresIT. Los escenarios H conservan los mensajes y resultados de las operaciones reales de P3 anteriores al corte.

| Módulo / método | Acción | Recurso, referencias y cambio | Actor / instante | Público | Estado, prueba y límite |
|---|---|---|---|---|---|
| ReportService.create | REPORT_CREATED | R, I, v0 | informante / alta | CREATED | V A y E2E |
| ReportService.create | INCIDENT_CREATED | I, v0, categoría si existe | informante / alta | — | V A; misma orden |
| ReportService.patch | REPORT_UPDATED | R, I, v | titular o personal / corrección | UPDATED | V R y H corrections; no incluye texto |
| CatalogChanges.classification desde ReportService.patch, ProcessingService.review/refer y DuplicateService.associate | INCIDENT_CLASSIFIED | I, categoría previa y nueva si existen, v | autor / cambio efectivo | — | V P3 archiveAndClassificationAreAtomicAndIndependentOfTheRanking para asociación. I para variantes no cubiertas |
| ProcessingService.review | REPORT_REVIEWED | R, I, revisión, decisión, estado, v, categorías y motivo público si procede | revisor / revisión | REVIEWED | V H information, rejection, transfer |
| ProcessingService.respond | REPORT_INFORMATION_RESPONDED | R, I, revisión, respuesta, estado, v | titular / respuesta | INFORMATION_RESPONDED | V H information; sin texto |
| ProcessingService.prioritize | INCIDENT_PRIORITY_CHANGED | I, decisión, prioridad previa si existe y actual, v, departamento si procede | decisor / decisión | PRIORITY_CHANGED | V H transfer; sin justificación |
| ProcessingService.refer | DEPARTMENT_REFERRED | I, derivación, departamento destino | responsable / derivación | DEPARTMENT_REFERRED | V P3 routingTransferAndLateReportsFollowCurrentDepartment; no duplica el cambio inicial |
| ProcessingService.refer | DEPARTMENT_TRANSFERRED | I, derivación, departamento anterior y nuevo | responsable / transferencia | DEPARTMENT_TRANSFERRED | V P3 y H transfer |
| DuplicateService.associate | REPORT_REASSOCIATED | R, I origen incluso eliminado, destino, v | responsable / associatedAt | — | V P3 archiveAndClassificationAreAtomicAndIndependentOfTheRanking y H reassociation |
| DuplicateService.associate | INCIDENT_ARCHIVED | I original, destino, v | responsable / asociación | — | V P3 archiveAndClassificationAreAtomicAndIndependentOfTheRanking y stageThreeCommentsAndArchive. Solo si se conserva |
| WorkHistoryRepository.create | WORK_ASSIGNED | asignación, I, departamento, equipo o episodio | responsable / asignación | — | V P3 workCollectiveAcceptanceAndUrgentWithdrawal |
| WorkHistoryRepository.accept | WORK_ACCEPTED | asignación, I | ejecutor / aceptación | — | V P3, ganador único |
| WorkHistoryRepository.ended desde end y UrgentWithdrawal.withdraw | WORK_ENDED | asignación, I, resultado: retirada, sustitución o resolución | responsable, técnico o administrador / fin | — | V P3; relevo correlacionado con nueva asignación |
| WorkHistoryRepository.transition desde record/referred y UrgentWithdrawal.withdraw | INCIDENT_STATUS_CHANGED | I, transición, estado anterior y nuevo, asignación cuando aplica | autor / transición | WORK_ASSIGNED, IN_PROGRESS, ASSIGNED_TO_DEPARTMENT, RESOLVED, REOPENED, CLOSED | V H work y P3 stageThreePublicTracking; PENDING inicial se excluye |
| CommentService.post | COMMENT_CREATED | comentario, I, visibilidad | autor / publicación | — | V P3 stageThreeCommentsAndArchive |
| AttachmentService.attachPhoto | ATTACHMENT_CREATED | adjunto, R, I | autor / confirmación | — | V AttachmentServicePostgresIT |
| AttachmentService.deleteAttachment | ATTACHMENT_DELETED | adjunto, R, I | autor de baja / baja | — | V AttachmentServicePostgresIT |
| WorkEvidenceService.upload | TECHNICAL_EVIDENCE_CREATED | evidencia, asignación, I | técnico / confirmación tras PUT | — | V P3 stageThreeWorkPhotosRolesAndLifecycle |
| WorkEvidenceService.delete | TECHNICAL_EVIDENCE_DELETED | evidencia, asignación, I | autor de baja / baja lógica | — | V P3 mismo ciclo; sin datos de almacenamiento |
| StaffInvitationService.create | STAFF_INVITATION_CREATED | invitación, rol, ámbito y departamento si aplica | admin / emisión | — | V S; sin destinatario ni código |
| StaffInvitationService.redeem | STAFF_INVITATION_REDEEMED | invitación, rol, ámbito y departamento si aplica | receptor / canje | — | V S |
| StaffInvitationService.revoke | STAFF_INVITATION_REVOKED | invitación, rol, ámbito y departamento si aplica | admin / revocación | — | V E y S. No revoca un rol ya concedido |
| StaffInvitationService.redeem | USER_ROLE_GRANTED | usuario, rol global | receptor / canje | — | V S, incluido AUDITOR |
| Sin operación global | USER_ROLE_REVOKED | usuario, rol | sin emisor | — | P acción reservada. La revocación por SQL de AuditAccessPostgresIT prueba autorización, no un productor |
| UserService.updateUser | USER_ACTIVATED | usuario, inactivo → activo | admin / updatedAt | — | V E. Sin evento al repetir el estado |
| UserService.updateUser | USER_DEACTIVATED | usuario, activo → inactivo | admin / updatedAt | — | V P3 workCollectiveAcceptanceAndUrgentWithdrawal; incluye cada retirada efectiva |
| DepartmentMembershipService.open desde redeem o assign | DEPARTMENT_MEMBERSHIP_STARTED | episodio, usuario, departamento, rol | receptor o actor explícito de alta interna / joinedAt | — | V S para canje; I DepartmentMembershipPostgresIT para alta directa |
| MunicipalOrganization.end | DEPARTMENT_MEMBERSHIP_ENDED | episodio, usuario, departamento, rol | responsable / leftAt | — | V P3 municipalRevocationRetainsOtherRolesAndProtectsAssignedWork |
| MunicipalOrganization.create | TEAM_CREATED | equipo, departamento, activo, v | responsable / alta | — | V P3 workCollectiveAcceptanceAndUrgentWithdrawal |
| MunicipalOrganization.edit | TEAM_UPDATED | equipo, departamento, v, activo antes/después, indicadores | responsable / updatedAt | — | V P3 collectiveWorkUsesCurrentMembershipTime, con repetición |
| MunicipalOrganization.join | TEAM_MEMBERSHIP_STARTED | adscripción, usuario, equipo, departamento, episodio | responsable / joinedAt | — | V E y P3 municipalRevocationRetainsOtherRolesAndProtectsAssignedWork |
| MunicipalOrganization.leave/end | TEAM_MEMBERSHIP_ENDED | adscripción y mismas referencias | responsable / leftAt | — | V P3, dos bajas en la misma orden; I para baja simple |
| DepartmentService.create | DEPARTMENT_CREATED | departamento, activo | admin / alta | — | V E y DepartmentPostgresIT |
| DepartmentService.patch | DEPARTMENT_UPDATED | departamento, activo antes/después, indicadores | admin / updatedAt | — | V DepartmentPostgresIT realJwtUsesCurrentDatabaseRolesAndVerification |
| CategoryService.create | CATEGORY_CREATED | categoría, activo | admin / alta | — | V E y CategoryPostgresIT |
| CategoryService.patch | CATEGORY_UPDATED | categoría, activo antes/después, indicadores | admin / instante de guardado | — | V CategoryPostgresIT realJwtUsesEffectiveRolesVerificationAndRevocation |

Los cambios efectivos emiten nameChanged, descriptionChanged y codeChanged (este último no aplica a categoría) con valor textual true sin replicar texto libre. Los antiguos v2 sin indicadores son válidos: no inferir campos modificados al leerlos. No hay instantáneas de cada versión del catálogo.

WorkService orquesta las órdenes. WorkQueries, ProcessingQueries e IncidentService consultan los datos. AccountWork delega la retirada de asignaciones a UrgentWithdrawal; MunicipalCatalog aporta normalización. No se emiten hechos adicionales por esas lecturas o helpers. La revocación departamental finaliza episodios y adscripciones, la retirada de trabajo finaliza una asignación y la invalidación de token afecta a la sesión. Ninguna equivale a eliminar un rol global. No hay productor para operaciones futuras de negocio ni garantía de cobertura global de RF18.

## Alcance de la comprobación

Cada acción emitida dispone de al menos una evidencia representativa. Los 36 emisores se cuentan por código de acción, no por método ni combinación de permisos. No se ha recorrido por HTTP cada variante de clasificación, cada modalidad de baja de equipo ni cada camino de concesión departamental. El comportamiento de estas variantes se identifica por separado. El inventario municipal también incluye funcionalidades futuras como actuaciones asistidas y vinculación de activos que no tienen una operación disponible en esta entrega.

El contrato conserva estados, versiones e identificadores operativos. Los indicadores cerrados de edición evitan que dos cambios de catálogo con el mismo estado activo sean indistinguibles y evitan almacenar descripciones o nombres. Se comprobaron seis mensajes v2 ya publicados y ninguno pendiente en el ensayo anterior al ajuste. Los indicadores son opcionales para poder leer y reproducir los cuerpos existentes. Antes de activar la publicación, comprobar que [todos los lectores aceptan el catálogo](../deployment.md#orden-de-activación-y-comprobación).
