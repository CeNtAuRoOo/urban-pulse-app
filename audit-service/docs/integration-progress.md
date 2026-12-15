# Segunda entrega: registro de continuidad

Fecha: 2026-12-15 (Europe/Madrid). Rama `feature/audit-service-integration`, base
`3a7119d85fe6779dbee0abe6a583ecc6ae6ecede`. Árbol inicialmente limpio. Sin commits,
push, cambios cloud ni eliminación de datos locales.

## Estado por fases

| Fase | Estado | Evidencia / siguiente paso |
| --- | --- | --- |
| 0 Análisis | Revisado | Documentación, inventario JPA/JDBC y pruebas iniciales |
| 1 Contrato | v2 implementado | v1 inmutable; v2 cerrado y cola separada |
| 2 Outbox | 6 IT superadas | Misma transacción JPA/JDBC; contenido validado e inmutable |
| 3 Publicador | E2E superado | Reservas recuperables, confirms y mandatory |
| 4 Productores | Implementados | Indicadores de catálogo y matriz de 36 acciones emitidas y 1 reservada |
| 5 AUDITOR | Implementado y probado | Identidad, invitaciones, SQL, contratos y seguridad |
| 6 Historial | 6/6 casos equivalentes | 33 entradas, 13 tipos y paginación |
| 7 Retirada local | Implementada | V4 con protección de archivo, tras equivalencia de 6 escenarios |
| 8 Infraestructura | Compose E2E probado | Compose real y recuperación de RabbitMQ |
| 9 Frontend | Implementado | Panel, Mis reportes, historial independiente y k6 migrados; imagen HTTPS verificada |
| 10 Cierre | Preparado para revisión humana | [Resultados, incidencias y límites](verification-integration.md). El check de OpenAPI difiere del índice por el contrato actualizado. |

## Decisiones de trabajo

- Conservar arquitectura y pruebas de la primera entrega, incluida autorización REST,
  revalidación y CSRF de las cadenas nuevas.
- No modificar las migraciones ya aplicadas. Añadir versiones sucesivas. La retirada V4 requiere una revisión previa de los datos.
- Tras validar equivalencia, V4 retira audit_events del backend. No se aplica sobre históricos no archivados.
- Mantener bloqueos y reloj de negocio de Tramitación III. El publicador nunca
  mantiene bloqueos de dominio durante operaciones de red.
- Correlación por transacción distinta del UUID del evento y del hecho de dominio.
- Los textos internos de comentarios, notas y razones no se copian al transporte.

## Pruebas iniciales ejecutadas

| Comando | Resultado |
| --- | --- |
| `mvn -B -ntp -f backend/pom.xml test` | 228 pruebas, 0 fallos/errores/omitidas, BUILD SUCCESS |
| `mvn -B -ntp -f audit-service/pom.xml test` | 24 pruebas, 0 fallos/errores/omitidas, BUILD SUCCESS |

El 15 de diciembre, Audit Service: 24 unitarias + 26 IT sin errores. Backend: 228 unitarias superadas tras añadir el doble de AuditRecorder. La primera verificación completa detectó comprobaciones de esquema V1 y precisión de fechas de catálogos; corregidas y verificadas.

Ensayo real con el perfil mínimo de identidades: alta 01a27906-38c3-7cbe-b68a-099b4af03112 mientras RabbitMQ estaba parado, dos hechos correlacionados, reintento, restauración y evento 01a27906-3990-75b6-a29a-4a3a44a6f0c6 recuperado en PostgreSQL y por REST. ADMIN y AUDITOR leen, OPERATOR y ciudadano reciben 403. Historial propio 200, AUDITOR ajeno 404.

## Inventario técnico inicial

Antes del corte, productores locales: `ReportService`, `ProcessingService`, `AttachmentService`,
`StaffInvitationService`. Lectores: `ReportService`/`TrackingRepository`,
`IncidentRepository.needsArchive`, `EmailVerificationCleanup` y seed SQL.

Tramitación III usa JDBC además de JPA: `WorkHistoryRepository` y
`UrgentWithdrawal` escriben asignaciones y transiciones. Una desactivación urgente
puede finalizar múltiples trabajos en un mismo instante efectivo. Las fotos técnicas
confirman metadatos en otra transacción después del PUT; auditar dentro de esa
confirmación, nunca antes de la revalidación.

## Cierre · 15/12/2026

- Recuperación: Failsafe confirma 6/6 IT, 0 errores, fallos u omisiones (seed doble con validación de todos los cuerpos y cinco pruebas de tramitación). Suite anterior 228+279 backend, 24+26 auditoría, 19 frontend, 81 offline y 23 checks reales k6. E2E con caída de broker e ingesta sin backend superado. No son resultados definitivos de cambios posteriores. Docker local activo, base verificada. Siguiente: salud de ambos consumidores y configuración Expo.

- Salud: ambos consumidores obligatorios. Verificación focalizada de AuditServiceIT superada (parada individual, 503, recuperación, liveness y caída de identidad). Configurados ambos orígenes públicos en Expo y perfil web. En el proyecto de ensayo había 6 eventos v2 publicados y 0 pendientes; ampliar v2 solo con claves opcionales.

- Imagen Docker web construida con https://audit.urbanpulse.test; perfil web y CORS coordinados. Encontrado también el cliente de prueba integration.cjs: ahora usa el servicio de auditoría. Nuevos indicadores v2 de catálogo y pruebas de no-op. Capturando la referencia de equivalencia antes del corte.

- Matriz: 37 acciones, 36 emisores; USER_ROLE_REVOKED sin operación de negocio. Pruebas focalizadas de catálogo correctas. Seis capturas de ProcessingPostgresIT con 33 entradas y 13 tipos públicos comparadas con Audit Service por fecha, texto, actor, detalles, orden y paginación: 6/6. Sin clientes pendientes del historial principal tras revisar también scripts, contratos y fixtures. Se procede al corte V4 protegido.

- Corte de código: eliminados los cuatro escritores antiguos, repositorios, entidad, DTO, endpoint y FK local; semilla con etapa SQL temporal y pruebas de actualización V3→V4. En ejecución verificaciones del corte. Las versiones anteriores de la suite no se imputan a V4.

- Corte V4. Pasan las 4 unitarias y las 7 IT seleccionadas, incluidas migración, semilla, limpieza de usuarios y tramitación. Audit Service supera 24 unitarias y 34 IT. Se inicia la verificación completa del backend y del Compose independiente.

- El modo independiente pasó verify-compose.ps1 con caída del doble HTTP, reinicio e ingesta. Ensayo de inspect y replay-one con dos mensajes sintéticos sobre la DLQ real, uno por versión, con una fila por UUID y cola vacía. Frontend final 19/19, TypeScript, lint y exportación web correctos.

- V4 y recuperación E2E integradas verificadas en up-audit-check-close. k6 real supera 23/23 comprobaciones con 16 peticiones sin fallo. Javadoc correcto con 100 avisos. Redocly de auditoría sin errores, 4 avisos. Configuración de Compose local, demo y web válida.

- El primer verify completo tras V4 revela una preparación de Mockito fuera de la transacción obligatoria de Outbox y un segundo error derivado en StaffInvitationPostgresIT. Sustituida la preparación por una restricción de prueba PostgreSQL temporal para acreditar rollback de emisión, canje y revocación. Pendiente revalidación. El navegador superó la revisión con las API reales y 4 anchuras. Ensayo HTTP adicional: siete acciones de catálogo, organización, cuenta e invitación verificadas en destino.

- StaffInvitationPostgresIT 25/25 y ReportServiceTest 4/4. Repetición global sobre copia aislada de Maven (292 entradas SHA-256 idénticas). Demo en up-audit-check-seed15 con 11 572 mensajes, segunda carga omitida por el marcador como se esperaba. Pendiente cotejo final de identificadores tras la publicación asíncrona.

- Comprobación de demo: 11 572 UUID únicos en origen y destino, comparación directa de las listas ordenadas sin diferencias. Todos publicados y sin failure_code. Colas v1, v2 y DLQ vacías. Proyectos de prueba detenidos sin eliminar volúmenes. Dos pruebas de privacidad seguían pidiendo la ruta de dominio retirada, se adaptaron a los permisos delegados y a los hechos de Outbox.

- Dos IT de tramitación ajustadas y superadas junto a cuatro unitarias. Iniciado clean verify -Ppostgres-it definitivo desde la raíz sobre los últimos cambios de pruebas. Redocly identifica los avisos de licencia y servidor. Comprobados enlaces a la documentación y revisión de ficheros privados.

- Tras la interrupción de terminal se repitió la suite completa en el repositorio. Resultado final del 15/12/2026 confirmado por Maven y XML, con 227 unitarias y 278 IT del backend, 24 unitarias y 34 IT de Audit Service. Cero fallos, errores u omisiones. Frontend 19/19, k6 offline 82/82 y 23/23 comprobaciones reales. Esquemas y sincronización correctos. SHA-256 de los artefactos reproducibles comprobados de nuevo.

- Revisión Git sobre 158 rutas, sin cambios en el índice ni errores de espacios. Quedan la revisión humana, la comparación de OpenAPI tras incluir los artefactos y los límites de operación detallados en el informe. No se ha ejecutado CodeQL ni se ha creado una PR.
