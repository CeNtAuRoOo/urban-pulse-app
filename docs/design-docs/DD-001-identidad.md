# DD-001 — Identidad y acceso municipal

Descripción retrospectiva del backend. El mismo usuario puede actuar como ciudadano y recibir permisos municipales. La API autentica en Spring Security y vuelve a comprobar cuenta y permisos en PostgreSQL. Un fallo de acceso a la persistencia debe distinguirse de una credencial inválida.

## JWT y Spring Security

- Tokens de acceso **HS256** de **7200 segundos (2 horas)**, con `sub`, `iat`, `exp`, `iss` y `ver`; no hay refresh token.
- `JWT_SECRET` se suministra externamente, en Base64 de al menos 32 bytes aleatorios; `JWT_ISSUER` configura el emisor. No versionar claves reales ni utilizar valores de `application-test.properties` fuera de tests.
- `DatabaseJwtAuthenticationConverter` consulta **en cada petición protegida** el usuario, actividad, `tokenVersion`, rol base `CITIZEN` y **roles globales vigentes** en PostgreSQL. Los roles no se toman del JWT como autoridad permanente.
- La autoridad `EMAIL_VERIFIED` solo se concede si `User.emailVerified=true`; las rutas protegidas la exigen, salvo confirmación/reenvío/cambio de contraseña y excepciones de autenticación previstas. Una cuenta pendiente recibe `403 EMAIL_NOT_VERIFIED`.
- Confirmar el correo no modifica `tokenVersion`, por lo que el **mismo JWT** adquiere acceso normal en la petición siguiente. Canjear una invitación tampoco cambia la versión: el mismo JWT puede reconocer un nuevo rol global desde PostgreSQL.
- Cambiar la contraseña exige la vigente, utiliza BCrypt con coste 12, bloquea al usuario y aumenta **transaccionalmente** `tokenVersion`, de modo que los tokens previos dejan de funcionar en la próxima petición.

En registro y login, la identidad de sesión contiene identificador, nombre visible, verificación y roles globales. El login lee el estado necesario, calcula BCrypt sin ocupar una conexión y revalida la cuenta antes de emitir el token. El listado administrativo omite correo y episodios. El titular y ADMIN consultan las [pertenencias por cursor](../api/README.md#identidad-y-permisos). Perfil, actividad y mantenimiento de catálogos comprueban de nuevo credenciales y permisos dentro de la escritura.

## Verificación de correo y limpieza

La verificación utiliza códigos de **ocho dígitos decimales ASCII**, generados con `SecureRandom`, protegidos mediante HMAC-SHA256 con secreto independiente `EMAIL_VERIFICATION_SECRET` y **vigencia máxima de diez minutos**. No deben aparecer códigos en bases de datos en claro, JWT, respuestas HTTP o logs. Confirmación y reenvío validan el JWT y bloquean primero la cuenta y después el código. Se comprueban versión y estado tras la espera. La limpieza puede saltar una fila bloqueada y se vuelve a intentar en el siguiente barrido.

`EmailVerificationService` confirma o reemite, y `VerificationEmailListener` entrega por `EmailSender` mediante `@TransactionalEventListener(AFTER_COMMIT)`. `EmailVerificationCleanup` limpia códigos vencidos y cuentas que siguen sin verificar tras **24 horas**, con barrido ordinario horario, lotes acotados y `SKIP LOCKED`. `EMAIL_VERIFICATION_CLEANUP_CRON` permite configurar su calendario; `-` lo desactiva en tests. No aplicar esta limpieza en un entorno compartido sin revisar las nuevas FK y política de retención.

## SMTP en desarrollo y fallos de entrega

`shared/mail/EmailSender` abstrae el envío; `SmtpEmailSender` utiliza Spring Mail y configuración externa (`MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM`, opciones AUTH y STARTTLS). En Compose de desarrollo, Mailpit captura mensajes en `mailpit:1025` con interfaz pública `http://localhost:9999` (puerto interno 8025). No hay proveedor SMTP de Internet ni garantía de entrega; la falta de outbox significa que **fallo de envío después del commit no revierte los datos**. Para verificación existe reenvío manual; para invitaciones no existe y se usa revocación/nueva emisión.

## Cuotas, validación, errores y privacidad

El backend reutiliza `shared/ratelimit/InMemoryRateLimiter` con token buckets **locales a la instancia** y memoria acotada. Las políticas de auth incluyen registro por IP **5/300 s**, login por IP **20/1200 s** y login por correo **5/300 s**; la configuración de verificación aplica confirmación usuario **5/3600 s**, IP **30/3600 s**, reenvío cooldown **1/60 s**, usuario **5/86400 s** e IP **20/3600 s**. El límite protector de cuerpo para los cinco POST de autenticación y los tres de invitaciones es **16 KiB** medidos al leer. El resto de escrituras JSON admite hasta **64 KiB**. Los contadores se pierden al reiniciar y no son distribuidos. Se usa la IP de conexión, sin confiar en `Forwarded` ni `X-Forwarded-For` proporcionadas por clientes.

Las respuestas siguen un `ProblemDetail` uniforme: `400` para JSON no interpretable o tipos erróneos, `413` por exceso de cuerpo, `415` por formato de entrada incompatible, `406` por representación de éxito inaceptable, `401` para credenciales, JWT, cuenta o rol base inválidos; `403` para acceso sin permisos/correo pendiente; `409` para email ya existente; `422` para datos interpretables no válidos; `429` con `Retry-After` para cuota; `503` para indisponibilidad tipada de PostgreSQL y `500` saneado para fallos internos. No divulgar contraseñas, tokens, códigos, HMAC ni SQL interno en respuestas o logs. Evitar depender de cadenas de mensajes para control de errores en el cliente; emplear sus códigos.

El [diagnóstico de identidad](../observability.md#registros-json) usa la correlación elegida por el servidor. El estado HTTP permite distinguir rechazos, límites y errores de disponibilidad sin identificar cuentas. La fase `smtp_send` mide el envío posterior al commit. Los avisos de verificación e invitación conservan el tipo de error sin exponer códigos, destinatarios ni el mensaje del proveedor.

## Incorporación de personal

1. Solo `ADMIN` activo con `CITIZEN` y `EMAIL_VERIFIED` puede emitir, listar, consultar y revocar. Spring Security aplica autorización real; `x-roles` solo documenta.
2. Emitir crea `StaffInvitation` y su hecho en la Outbox. La cuenta destinataria puede no existir. Email normalizado exactamente como `User.normalizeEmail` (trim/minúsculas), obligatorio y de máximo 254 caracteres.
3. `OPERATOR`, `ADMIN` y `AUDITOR` son globales invitables y no admiten `departmentId`, ni siquiera `null`. `TECHNICIAN`/`DEPARTMENT_COORDINATOR` requieren departamento existente y activo al emitir y al canjear. `CITIZEN` no es invitable. `Department` se comparte con la administración de Departamentos de `organization`, que ofrece listado, detalle, alta y PATCH; Invitaciones reutiliza su entidad, repositorio y bloqueo de fila. La adscripción a equipos es posterior al canje.
4. El destinatario se registra en `/auth/register`, verifica su correo o utiliza una cuenta ya verificada. Solo envía `invitationCode` al canje autenticado. `User.email` debe coincidir con `StaffInvitation.email`. No se alteran identidad, contraseña, correo, `tokenVersion` ni permisos anteriores.
5. Vigencia por defecto de **siete días exactos de 24 horas** desde `createdAt`, a precisión de microsegundo. `security.staff-invitation.ttl-days` admite 1..30; el cliente no establece `expiresAt`. El canje y la revocación requieren `[createdAt, expiresAt)` tras los bloqueos y en el instante efectivo. Un registro futuro puede figurar como ACTIVE aunque aún no sea utilizable. `ACTIVE`, `REDEEMED`, `REVOKED`, `EXPIRED` se derivan de fechas; no hay columna `status`, reactivación ni scheduler de invitaciones.
6. `SecureRandom` genera 32 bytes (256 bits) Base64URL canónicos sin padding, de 43 caracteres. Solo se almacena HMAC-SHA256 con propósito y clave específica (`bytea` de 32 bytes e índice único), separado de JWT y verificación de correo. `STAFF_INVITATION_SECRET` se suministra externamente como Base64 de al menos 32 bytes. Rotarlo invalida códigos pendientes; no hay keyring.
7. El código llega exclusivamente mediante `EmailSender`/SMTP, tras commit y fuera de la transacción. Evento temporal y componentes evitan filtraciones por logs/serialización. El correo en español informa de registro/verificación/login, rol, departamento y expiración UTC, con HTML escapado. `POST` devuelve `201 InvitationDTO`, `Location` hacia GET y `Cache-Control: no-store`, sin código ni HMAC en respuesta.
8. SMTP sencillo, sin outbox ni reintentos. Fallo tras commit conserva invitación, y solo se registra tipo de excepción. El administrador puede revocar y emitir otra. Mailpit captura localmente; no acredita entrega externa. `201` **no** garantiza recepción.
9. Emisiones duplicadas permitidas. Un permiso global o pertenencia departamental activa idéntica responde `409 PERMISSION_ALREADY_GRANTED` sin consumir. `UserRole` mantiene PK compuesta; `DepartmentMembership` conserva historia e índice único parcial sobre `(user_id, department_id, role_code) WHERE left_at IS NULL`.
10. Concesión, canje y auditoría comparten una transacción local. Un fallo de permiso, consumo o registro de Outbox revierte el conjunto. Bloqueo pesimista de **usuario, invitación, departamento**; el del usuario serializa códigos diferentes y coordina autenticación. Revalidación de cuenta, `CITIZEN`, correo, `tokenVersion`, departamento y expiración (también después de esperar). Restricciones SQL son protección adicional; las colisiones de permisos conocidas se traducen a `409`.
11. La revocación exige una invitación aún utilizable y guarda `revokedAt`/`revokedBy` y auditoría. Fuera del intervalo o en estado final devuelve `409 INVITATION_NOT_ACTIVE`. SQL impone fechas/actores coherentes y exclusión entre canje y revocación. No se borran invitaciones para revocarlas.
12. La [matriz del productor](../events/producers.md) describe los hechos de emisión, canje, revocación y concesión, con rol, ámbito y departamento cuando corresponde. Se excluyen secretos y correo del invitado.
13. FK de usuarios/departamentos históricos con `ON DELETE RESTRICT`, sin cascadas destructivas. Las altas de actores y titulares de permisos exigen cuenta verificada. La limpieza conserva cualquier cuenta con referencias históricas y la excluye antes de limitar el lote. El destinatario es correo sin FK: eliminar una cuenta sin verificar tras 24 h no afecta a su invitación y permite registro nuevo con el mismo email.
14. Limitación de canje después de autenticar, antes de HMAC/bloqueos: usuario **10/900 s** e IP **30/900 s** con reposición gradual, en memoria por instancia. Dirección de conexión, sin confiar en `Forwarded`. Se consume IP y luego usuario, sin reembolso del primer bucket. Cuotas distintas de las de autenticación.
15. Listado con filtros exactos por estado/email/rol/departamento ejecutados en SQL, `page=1`, `pageSize=20` (máximo 100), orden `createdAt DESC, id DESC`, metadatos `PageMetadata`, offset máximo `Integer.MAX_VALUE` (`400 INVALID_PARAMETER` si se supera). Contenido y total usan una instantánea local. Las inserciones concurrentes pueden desplazar las páginas siguientes.

## Validación

Las suites de autenticación, verificación, invitaciones y administración comprueban revocación, cambio de contraseña, canjes concurrentes y conservación del último ADMIN. El control por departamento depende del recurso y del caso de uso. [ADR-005](../adr/ADR-005-jwt-spring-security.md) · [ADR-007](../adr/ADR-007-invitaciones-personal.md) · [Contrato](../api/README.md) · [Evolución](../pending.md#seguridad).

## Vigencia del permiso municipal

La invitación concede un episodio departamental. La coordinación administra adscripciones dentro de su departamento y ADMIN puede revocar el episodio. La salida de un equipo conserva el permiso técnico. La baja de cuenta se coordina con la retirada de trabajos sin relevo. [Pertenencias](../adr/ADR-013-pertenencias-usuarios-departamentos.md) · [Protocolo de bloqueo](../architecture.md).

## Nota de implementación de auditoría · 15/12/2026

El rol global AUDITOR se concede mediante invitación global y se valida con la cuenta vigente. Habilita la consulta general de auditoría sin añadir privilegios de OPERATOR o ADMIN ni ampliar el acceso a reportes ajenos. El canje y la concesión generan eventos distintos correlacionados. [Decisiones de integración](../operations.md) · [Pruebas](../testing.md#integración-del-15122026).
