# Política de seguridad

UrbanPulse es un proyecto universitario en desarrollo cuyo repositorio de código es **público**. El hecho de que su código sea visible no autoriza a compartir credenciales o datos personales.

## Comunicación privada de vulnerabilidades

No publicar pruebas de explotación, tokens, credenciales ni datos personales en Issues o Pull Requests públicos. Comunicar el problema por un canal privado acordado con los responsables del proyecto. Si GitHub habilita la función de **notificación privada de vulnerabilidades** (_Private Vulnerability Reporting_) para este repositorio, utilizarla preferentemente. No se presupone que dicha función esté activada.

## Secretos y configuración

- Nunca versionar `.env` reales, contraseñas, tokens de usuario, secretos JWT, claves privadas ni credenciales JDBC o S3 de Neon.
- En cada componente, `.env.example` enumera las claves sin valores. Los archivos privados `.env.development` y `.env.production` permanecen fuera de Git. El segundo contiene marcadores pendientes y queda excluido de las ejecuciones y pruebas locales.
- Las variables Expo `EXPO_PUBLIC_*` **son públicas y nunca deben contener secretos**. En el cliente solo se incorporan los tres orígenes de API. Revisa el contenido de la exportación antes de publicarla.
- El cliente guarda el token de acceso y su caducidad en `sessionStorage` por pestaña o en SecureStore en Android e iOS. Los scripts del mismo origen pueden leer el almacenamiento web. Evita incluir scripts de terceros. Al salir se borran la credencial local y las consultas de la sesión. El servidor comprueba la vigencia del token y los permisos en cada operación.
- El mapa usa geometría local. Al activar el callejero se solicitan teselas a OpenStreetMap. El proveedor recibe la IP y la zona visible. Revisa su [política de uso](https://operations.osmfoundation.org/policies/tiles/) antes de la distribución. Solicita únicamente ubicación en primer plano y a petición del usuario.
- Aplicar mínimo privilegio, autorización en el backend y HTTPS en el despliegue.
- No incluir datos personales reales ni fotografías sensibles en tests, ejemplos, capturas o Issues. No ejecutar tests automáticos compartidos contra Neon `production` ni dar acceso al frontend a PostgreSQL o al bucket S3 privado.

## Entorno local y CI

El [entorno de desarrollo](docs/development.md#procedencia-de-la-configuración) usa la configuración del backend para el dominio, la cuenta del productor y la delegación. La cuenta sintética de administración se reserva al broker y al aprovisionador. Solo auditoría recibe las credenciales del consumidor entre las aplicaciones. Evita exportar variables de otros entornos o imprimir la configuración resuelta. La base local no aísla un bucket externo.

En desarrollo, el dominio, auditoría y RabbitMQ reciben volúmenes nuevos e independientes en cada arranque. El contexto conserva su propio volumen de desarrollo. El ensayo integrado manual usa cuatro volúmenes de datos separados, credenciales sintéticas y almacenamiento inactivo. Arrancar un proyecto nuevo con puertos propios para pruebas. No mezclar copias de distintos instantes. Consulta el [procedimiento de recuperación](docs/operations.md#recuperación).

GitHub Actions tiene permisos `contents: read` y checkout sin persistir credenciales. Las IT emplean contenedores desechables, dobles S3 y conexiones HTTP locales. El ensayo integrado modifica únicamente su proyecto efímero. Escribe hechos, interrumpe dependencias y fuerza reentregas para verificar recuperación. La CI de k6 utiliza respuestas sintéticas. La [batería HTTP de k6](k6/README.md) requiere su propio laboratorio, nunca el Compose de trabajo. Los perfiles de proveedor quedan fuera de la CI ordinaria y requieren [consentimiento independiente](backend/README.md#pruebas-externas-excluidas).

## Consola local y consultas municipales

Activa [Swagger UI](tools/openapi/README.md) solo en el equipo de desarrollo, con identidades sintéticas. Usa el origen exacto `http://127.0.0.1:8890` y nunca un comodín. El servidor de documentación no incluye rutas internas ni reenvía llamadas. No pegues claves técnicas, tokens personales ni ejemplos curl con autorización en conversaciones, registros o capturas. El selector descarta la autorización al cambiar de contrato. Tras la prueba cierra la pestaña y detén la consola. La [evaluación de las dependencias de documentación](tools/openapi/README.md) distingue el árbol auditable de npm del código incluido dentro del generador.

La [estadística municipal](docs/adr/ADR-022-analitica-operativa.md) revalida el ámbito antes del acceso a la caché. Los filtros reducen el conjunto y la visibilidad ciudadana no amplía la selección operativa. La pérdida de JWT, verificación o permisos exige denegar la lectura aunque exista un agregado anterior. Mantén `no-store` en las respuestas privadas. No incorpores filtros, coordenadas, usuarios o claves de caché a las etiquetas de métricas.

## Diagnóstico y recogida de métricas

- Usa los [registros JSON](docs/observability.md#registros-json) con el nivel mínimo necesario. DEBUG solo amplía el detalle del código propio. No habilites volcado de cuerpos, SQL con parámetros, cabeceras, tokens ni tráfico de clientes. Mantén fuera de los registros las ubicaciones privadas, mensajes de excepciones, direcciones y enlaces temporales. Antes de compartir un diagnóstico elimina también los identificadores que puedan vincular recursos o personas.
- El dominio solo acepta la correlación de una petición delegada autenticada y con un único UUID válido. Nunca uses estos identificadores para autorizar. No incluyas UUID, cursores, información personal ni valores libres en etiquetas de métricas.
- `/actuator/prometheus` y `/metrics` requieren una credencial propia de recogida. No reutilices JWT, claves internas o de proveedor. No publiques 9091 ni des acceso a los visores desde redes no fiables. Prometheus local admite consultas sin autenticación y Grafana usa una cuenta sintética al crear su volumen. El receptor de escritura se reserva al laboratorio k6. Protege el motor Docker y el acceso a la máquina, incluida la lectura de variables y volúmenes.
- Valida con `-Action config` sin volcar entornos. Evita adjuntar logs completos, salidas de `docker inspect`, bases, históricos de Prometheus, capturas de sesiones o `k6/results`. Si hay una exposición, limita el acceso, rota la credencial afectada y sigue el canal privado de este documento. Consulta el [aislamiento para otro entorno](docs/deployment.md#observabilidad-en-un-entorno-de-destino).

## Dependencias y desarrollo

**Seguridad HTTP en esta etapa:** registro y login son públicos y están limitados por IP (login también por email normalizado); el cambio de contraseña, la confirmación y el reenvío exigen Bearer. Los cinco POST y las tres operaciones POST de invitaciones admiten hasta 16 KiB. Las demás escrituras JSON admiten 64 KiB. La lectura cuenta los bytes incluso sin longitud anunciada. Los errores internos y de base de datos se registran sin incluir contraseñas, JWT ni mensajes JDBC; indisponibilidad de PostgreSQL = `503`, credenciales/token inválidos = `401`. El limitador usa `getRemoteAddr()` con `server.forward-headers-strategy=none`; revisar el proxy confiable antes de exponerlo detrás de un balanceador.

Las [pruebas del cliente](docs/testing.md#cliente-expo) incluyen controles de permisos, sesiones revocadas, visibilidad, acceso a archivos y ausencia de reenvío automático. El análisis de dependencias y Expo Doctor, cuando esté disponible, complementan la revisión de seguridad.

Revisa `npm audit` y `npm audit --omit=dev`. El 24 y el 25/12/2026 ambos informaron de tres paquetes afectados con gravedad moderada en la cadena de `@expo/fingerprint` por `minimatch`. Los avisos afectan a la [optimización de patrones](https://github.com/advisories/GHSA-g3hv-75wg-m249) y a [escape](https://github.com/advisories/GHSA-c859-jr93-m5j4). El uso revisado en la herramienta de Expo no activa esas opciones. El 31/12/2026 se aplicaron parches compatibles del lockfile y quedaron esos tres avisos moderados tanto en el análisis completo como con `--omit=dev`. Mantén el seguimiento hasta disponer de una actualización compatible. Evita forzar una bajada del SDK con `npm audit fix --force`.

El bucket privado previsto en [ADR-004](docs/adr/ADR-004-neon-object-storage.md) se configura por entorno. Un HeadBucket histórico solo acredita aquella conexión. Las fotografías tienen autorización por reporte o asignación, subida y descarga privadas y saneamiento JPEG/PNG sin EXIF/GPS. Se ocultan autor y nombre de fichero a quien carece de acceso a la identidad del informante. Ante un commit incierto se conserva el objeto para [conciliación restringida](docs/design-docs/DD-003-evidencias.md#persistencia-y-concurrencia). Con dobles locales no se acredita moderación de contenido sensible ni un ciclo real S3 por las pruebas aisladas. Retención, purgado y reconciliación siguen pendientes. El módulo de autenticación ya incluye JWT HS256 de dos horas, BCrypt, control de rol `CITIZEN`, consulta de permisos vigentes en PostgreSQL, revocación mediante `tokenVersion` y limitación local por instancia. La rotación de claves, el despliegue HTTPS y el saneamiento de IP detrás de proxies se revisarán antes de producción.

**Correo y cuentas no verificadas:** la API solo permite cambiar contraseña, confirmar y reenviar con JWT válido mientras `emailVerified=false`; otras rutas protegidas responden `403 EMAIL_NOT_VERIFIED`. Los códigos de ocho dígitos se almacenan como HMAC, nunca en claro ni en logs, y su emisión está limitada por buckets de usuario/IP. Mailpit en desarrollo no entrega fuera del equipo. El envío transaccional tras commit no garantiza recepción y permite reenvío manual. Las cuentas sin verificar con más de 24 horas se eliminan por lotes solo si carecen de referencias históricas. La limpieza excluye antes del límite las cuentas con referencias municipales como pertenencias, invitaciones, reportes, trabajo o evidencias. La Outbox y el registro de auditoría guardan identificadores sin clave foránea a la cuenta. Guardar `EMAIL_VERIFICATION_SECRET` separado de `JWT_SECRET`, fuera de Git.

## Invitaciones municipales

ADMIN activo y verificado administra; el titular CITIZEN verificado canjea solo para
su propio correo normalizado. HMAC-SHA256 de códigos aleatorios de 256 bits, con
STAFF_INVITATION_SECRET externo e independiente del JWT y verificación. No se
expone código/hash por API ni en logs o auditoría. Rotar esa clave invalida los
códigos pendientes; coordinar revocación y nueva emisión. No hay reenvío de códigos.

Canje, permiso y registro en Outbox comparten transacción y bloqueos. SQL impide permisos
activos duplicados. Las nuevas FK históricas restringen borrado; destinatario email
sin FK permite limpiar cuentas pendientes sin referencias históricas.
Los POST de invitaciones reutilizan 16 KiB; buckets de canje 10/900 s por usuario y
30/900 s por IP, locales por instancia. Primer ADMIN, retirada de roles globales, cuota
de emisión por ADMIN, entrega fiable y SMTP productivo siguen fuera del módulo.
El [ensayo integrado](docs/testing.md#verificación-automática) utiliza material sintético y mantiene las bases en la red privada de Docker. Nunca reutilices esos datos en producción.

**Usuarios y pertenencias:** perfil propio y administración requieren cuenta activa y correo verificado; ADMIN global administra cuentas. PATCH solo admite `displayName` en el perfil y `active` en administración. Se protege al último ADMIN activo y verificado, también frente a bajas simultáneas. Las altas departamentales requieren cuenta activa/verificada; el historial nunca concede autoridad global. Las actualizaciones y la limpieza se coordinan mediante bloqueos de usuario. ADMIN puede finalizar un episodio departamental y sus adscripciones bajo protección del trabajo activo. La coordinación puede terminar una adscripción individual de su ámbito. RF18 sigue parcial. [Permisos y límites](docs/api/README.md#identidad-y-permisos).

## Incidencias

El alta de un reporte y la consulta propia requieren cuenta activa, CITIZEN y correo verificado. El listado administrativo está reservado a OPERATOR y ADMIN. El detalle y el historial admiten al titular y a esos roles. También permiten el acceso contextual de coordinación o ejecución a reportes validados. La corrección exige titularidad o permiso global, estado REPORTED e If-Match. Revisar la autorización transversal por ámbito y campo antes de ampliar tramitación.

404 oculta recursos ajenos; DTO de informante/actor solo contienen UUID y displayName. El historial filtra recurso/acciones permitidas y no devuelve JSONB arbitrario. Las respuestas privadas usan no-store; ETag/If-Match evita actualizaciones perdidas y el registro en Outbox comparte transacción. La proyección de auditoría es eventual. Las nuevas FK se conservan al limpiar cuentas no verificadas. Retención/anonimización, cuotas específicas de Incidencias y prevención distribuida de abuso siguen como decisiones futuras en el [registro de seguridad](docs/pending.md#seguridad).

## Delegación interna de Auditoría

La cadena de seguridad de `/internal/v1/audit-access/**` se evalúa antes que la pública. Requiere una clave técnica de 32 a 1024 caracteres ASCII visibles en `X-UrbanPulse-Service-Key`. La sonda de salud utiliza esa identidad. Las consultas requieren además el Bearer original, que el backend valida con la cuenta vigente. Si falta la clave en la configuración, la interfaz interna devuelve 503 y la API pública sigue disponible. Las respuestas internas llevan `Cache-Control: no-store`.

El microservicio revalida el contexto antes de entregar el historial. Una asignación técnica permite consultar reportes validados dentro de su ámbito con la identidad del titular ajeno oculta. La consulta general requiere ADMIN o AUDITOR. AUDITOR por sí solo no da acceso a expedientes. Un fallo de autorización delegada descarta los datos. El lector no recibe la clave JWT ni acceso SQL a la base municipal. Las credenciales del migrador, el escritor y los clientes de RabbitMQ son distintas. [Decisiones de seguridad](docs/adr/ADR-019-auditoria-integrada.md).

Los cursores están cifrados y autenticados con una clave Base64 de 32 bytes aleatorios distinta por servicio. Caducan a los quince minutos y vinculan identidad, filtros y ámbito. Revalidar permisos en cada lectura. No usar la clave JWT para cursores ni para el canal interno. Las tres API validan orígenes HTTP o HTTPS explícitos. El identificador de petición público se genera en el servidor. Solo se propaga al canal técnico autenticado, sin registrar tokens ni devolver detalles SQL.

## Contexto urbano

El dominio verifica el Bearer en `/internal/v1/context-access/me`. Este canal usa `CONTEXT_SERVICE_KEY`, distinta de `AUDIT_SERVICE_KEY`. Restringir ambas rutas internas a la red privada con TLS y excluirlas de la publicación web. Ningún lector comparte la firma JWT. El catálogo no admite acceso por clave técnica sola. El proceso de ingesta prescinde de credenciales de identidad y de AEMET. Mantener separadas las cuentas SQL, limitar los destinos de descarga y revisar los atributos y licencias antes de incorporar otra fuente. [Configuración](urban-context-service/README.md#configuración-y-privilegios).
