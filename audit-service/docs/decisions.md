# Decisiones de implementación y contrato REST

Revisión: 2026-12-02. Propuesta implementada; [DD-009 revisado](../../docs/design-docs/DD-009-auditoría.md) conserva autoría y estado de borrador. No se declaran ADR aprobados.

## Análisis y evolución

Se revisaron las convenciones del repositorio, DD-001/002/003, ADR-005/006/009/014, las API públicas, SecurityConfig, DatabaseJwtAuthenticationConverter, IncidentAccess, ReportAccess, ReportService, auditoría, migraciones y pruebas. DD-005/006/007/008 no estaban disponibles durante el análisis inicial. Se incorporaron después y se tuvieron en cuenta en la revisión de DD-009 del 03/12/2026. DD-009 se recibió como adjunto fechado 30/11/2026.

La primera implementación tenía dos pools JDBC y validación JWT local con una clave compartida. La indicación posterior del equipo sustituye esas decisiones: se elimina completamente la conexión de identidad, sus vistas, fixtures SQL y credenciales, así como el decodificador y el generador JWT. El backend conserva la única decisión de autenticación y autorización. Auditoría solo conoce capacidades del contrato REST y su propia base.

Las API públicas no proporcionaban exactamente este contrato: users/me expone datos y pertenencias innecesarios; las rutas de reportes no expresan todas las capacidades y etiquetas requeridas. Se añade un adaptador interno mínimo, reutilizando la seguridad y ReportAccess. No se trasladan reglas de dominio a auditoría.

## Contrato y seguridad entre servicios

[OpenAPI interno](../../docs/api/audit-internal/openapi.yaml), origen del backend, prefijo `/internal/v1/audit-access`:

| Operación GET | Datos y garantías |
| --- | --- |
| `/me` | contractVersion=1, userId, auditRead, securityRevision; sin roles completos ni email |
| `/reports/{reportId}/history-context` | Autentica y autoriza en la misma llamada; contexto del reporte, incidencia actual, associatedAt, estado, versiones y capacidades de proyección |
| `/health` | 204 si proceso y base principal están disponibles; solo identidad técnica |

Las dos primeras requieren el Bearer original del usuario y `X-UrbanPulse-Service-Key`. La segunda credencial se configura como `AUDIT_SERVICE_KEY`, mínimo 32 caracteres, independiente de cualquier clave JWT. Sin configurar, el contrato interno responde 503 y las API públicas siguen operativas. La cadena interna tiene prioridad y ámbito limitado; reutiliza JwtDecoder, DatabaseJwtAuthenticationConverter y manejadores existentes. La clave técnica incorrecta responde 403 SERVICE_FORBIDDEN, que auditoría convierte a 503 de dependencia, sin atribuirlo a permisos del usuario. Despliegue real: HTTPS y restricción de red; rotación coordinada del secreto pendiente de operación.

El contexto contiene includeIncidentEvents, identifyReporter y, solo si corresponde, visibleReporter (id/displayName). Las etiquetas actuales de destinos históricos se resuelven en una consulta desde associatedAt inclusive, sin HTTP por evento. Máximo 1000 etiquetas; un contexto excesivo se rechaza, no se recorta para autorizar. Ausencia de etiqueta para un evento sintético/histórico conserva el UUID y muestra «Departamento no disponible».

ADMIN habilita auditoría general en el backend actual. El contrato y los dobles prueban también AUDITOR; su incorporación al catálogo y gestión de identidad sigue pendiente. AUDITOR no concede acceso funcional por sí solo. ReportAccess resuelve la titularidad, el acceso global, la coordinación y el trabajo técnico vigente. La vía técnica exige un reporte validado y una asignación individual o de equipo elegible. Al cambiar la composición se vuelve a comprobar el permiso.

## Flujo y fallos

El filtro de Spring Security de auditoría recibe un Bearer opaco y obtiene el contexto inicial. Nunca interpreta su firma ni sus roles. AuthorizationService consulta la base propia y solicita de nuevo exactamente el mismo contexto al backend. Dos llamadas en el caso estable, tres como máximo si hay un cambio recuperable; se repite la consulta local una sola vez. Una revocación, denegación o fallo descarta el resultado. No hay caché de autorizaciones, reintento HTTP automático, WebFlux ni circuit breaker.

La decisión final corresponde a la última respuesta válida del backend. Los dos servicios tienen transacciones locales; no existe instantánea global ni transacción distribuida. Cambios posteriores a esa decisión no pueden revocar bytes ya enviados; cambios transitorios revertidos entre lecturas no se detectan como secuencia histórica.

RestClient síncrono: conexión 2s y lectura 3s por defecto, externalizadas entre 1ms y 30s. No sigue redirects. Respuestas limitadas a 64 KiB, JSON estricto (campos desconocidos, duplicados, coerciones, omisiones o incoherencias denegados). Estos límites por conexión/lectura no son un SLO global de petición. Tokens y claves no aparecen en URL, logs o errores; no habilitar trazas de cabeceras en operación.

| Situación | Respuesta de auditoría |
| --- | --- |
| Token ausente, inválido, caducado o revocado/cuenta desactivada | 401 |
| Correo sin verificar o capacidad general denegada | 403 |
| Reporte inexistente/ajeno sin autorización contextual | 404 |
| Backend caído, timeout, respuesta inesperada, error de credencial técnica | 503 |
| Base propia indisponible o contexto cambia dos veces | 503 |

ProblemDetail saneado y no-store. La ingesta nunca llama al backend. Liveness comprueba proceso; queries requiere base propia y sonda REST técnica; ingestion requiere base propia, RabbitMQ y consumidor activo. La sonda técnica comprueba conectividad y base principal, no representa la autorización de ningún usuario.

## Componentes conservados

Java 25/Spring Boot 4.1.3, JDBC, contrato JSON v1 y catálogo cerrado, V1, índices y JSONB; UUIDv7 y referencias históricas sin FK remotas; INSERT ON CONFLICT y comparación completa; transacción de inserción que termina antes del ACK; cuatro intentos con pausas 1/2/4s; quorum, DLQ persistente, credenciales Rabbit separadas; filtros, paginación, estadísticas SQL y proyección cerrada del historial.

La proyección conserva associatedAt inclusivo, orden ascendente tiempo/UUID y evita duplicar la transición derivada de una derivación. Oculta actores municipales, razones internas e identidad de otros informantes. Las lecturas de página/total y estadísticas usan REPEATABLE READ local. El registro general va en orden descendente. No hay snapshot entre páginas.

Referencias: [confirmaciones Spring AMQP](https://docs.spring.io/spring-amqp/reference/amqp/containerAttributes.html), [quorum y dead lettering](https://www.rabbitmq.com/docs/4.2/quorum-queues). Un nodo Rabbit local no acredita alta disponibilidad.

## Privilegios y despliegue

Un solo DataSource ordinario y un gestor transaccional, ambos de auditoría. Flyway usa usuario/contraseña distintos. V2 conserva V1 y revoca los SELECT/INSERT por defecto del propietario migrador y los permisos amplios heredados de audit_writer; concede únicamente SELECT/INSERT sobre audit_events. No puede leer Flyway ni tablas futuras, escribir cambios/borrados ni crear tablas. El propietario puede alterar triggers: no se ofrece inmutabilidad criptográfica.

El Compose de desarrollo todavía entrega la credencial de migración al proceso de arranque. Un despliegue productivo deberá separar la ejecución de migraciones y retirar esa credencial del proceso permanente. No confundir la separación de cuentas con aislamiento frente a una intrusión completa en el proceso.

Compose sustituye PostgreSQL de identidad por un doble HTTP Node sin paquetes adicionales. Los tokens fixture-* y controles /_fixture/* son exclusivamente de pruebas. El microservicio puede arrancar con el backend detenido. Los volúmenes propios de auditoría y Rabbit permanecen; no se elimina automáticamente el volumen antiguo de identidad.

## Segunda entrega y validación pendiente

Outbox, Polling Publisher y eventos reales de negocio; cobertura de acciones; gestión AUDITOR; coordinación de seeds; retirada de entidad/repositorio/tabla audit_events e historial del monolito; cambio local de needsArchive y EmailVerificationCleanup; frontend/dashboard/k6 y E2E integrado. Ninguna de estas funcionalidades se acredita por los fixtures.

Equipo/profesor deben validar contrato interno, clave técnica y topología de despliegue, límites operativos, revisión DD-009 y cambios futuros de ADR. TLS productivo, rotación, recursos cloud, backups, retención y carga siguen pendientes. Los resultados ejecutados se registran en [verificación](verification.md).
