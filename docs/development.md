# Desarrollo local

Usa PowerShell 7 y Docker con contenedores Linux y Compose v2. Los [comandos del proyecto](../scripts/README.md) ejecutan las aplicaciones dentro de Docker. Para el trabajo diario se montan el código fuente y las cachés. Las imágenes optimizadas se usan en los ensayos de integración.

## Configuración privada

Cada componente tiene su propia plantilla vacía. Desde la raíz, crea las copias de desarrollo que falten y completa los campos antes de arrancar.

```powershell
foreach ($service in 'backend', 'audit-service', 'frontend') {
    if (!(Test-Path "$service/.env.development")) {
        Copy-Item "$service/.env.example" "$service/.env.development"
    }
}
```

| Servicio | Configuración en Docker |
| --- | --- |
| [Backend](../backend/.env.example) | `SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/urban-pulse` y usuario `urbanpulse`. Elige la contraseña que usarán el backend, PostGIS y el seed. Activa `AUDIT_PUBLISHER_ENABLED=true`. El usuario `audit_producer` necesita su propia contraseña |
| [Auditoría](../audit-service/.env.example) | `AUDIT_DB_URL=jdbc:postgresql://audit-postgres:5432/audit`, escritor `audit_writer` y migrador `audit_owner`. Usa contraseñas distintas. Configura `BACKEND_BASE_URL=http://backend:8080` y el usuario `audit_consumer` con su contraseña |
| Ambos servidores | `RABBITMQ_HOST=rabbitmq`, `CORS_ALLOWED_ORIGINS=http://localhost:8888` e idéntica `AUDIT_SERVICE_KEY` de 32 a 1024 caracteres ASCII visibles. El aprovisionador crea las cuentas de publicación y consumo. Cada servicio define en sus propiedades el puerto 5672 y el vhost `urbanpulse` |
| Correo del backend | `MAIL_HOST=mailpit`, `MAIL_PORT=1025`, `MAIL_SMTP_AUTH=false`, `MAIL_STARTTLS=false` y un remitente en `MAIL_FROM`. Solo el usuario y la contraseña de Mailpit admiten valores vacíos |
| [Expo](../frontend/.env.example) | `EXPO_PUBLIC_API_URL=http://localhost:8080` y `EXPO_PUBLIC_AUDIT_API_URL=http://localhost:8081`. El navegador usa los puertos publicados. Expo integra estas URL públicas en el cliente |

### Procedencia de la configuración

- En `dev` y `backend` se cargan los archivos privados de desarrollo de los dos servidores. Solo `dev` necesita también el de Expo. El lanzador comprueba cada plantilla por separado antes de renovar los datos.
- [compose.env](../scripts/env/compose.env) contiene los parámetros de infraestructura y la cuenta sintética de administración del broker. Solo RabbitMQ y su aprovisionador reciben las credenciales de administración.
- `audit` usa [audit.independent.env](../scripts/env/audit.independent.env) con un doble HTTP de autorización y un emisor sintético. Compose también lee los parámetros sintéticos de PostGIS al interpolar el documento. No se inicia el backend.
- `integration` y el laboratorio usan [backend.integration.env](../scripts/env/backend.integration.env) y [audit.integration.env](../scripts/env/audit.integration.env). El almacenamiento de imágenes está inactivo. [frontend.test.env](../scripts/env/frontend.test.env) aporta los orígenes para la demostración web y las cuentas sintéticas para las pruebas de Node. Solo los dos orígenes pasan a Expo. La cuenta de demostración utiliza la contraseña del seed. Los archivos `*.local.env` quedan fuera de Git y los lanzadores no los cargan.
- Las pruebas Java tienen su propio `application-test.properties` en [backend](../backend/src/test/resources/application-test.properties) y [auditoría](../audit-service/src/test/resources/application-test.properties). Consulta la [estrategia de pruebas](testing.md).

Los archivos privados `.env.production` conservan `#####` donde falta proveedor o destino. Ningún modo de ejecución ni prueba los carga. Compose se usa exclusivamente en local. Evita exportar variables de otros entornos en la misma terminal. Para revisar el modelo sin imprimir secretos usa `./scripts/run.ps1 -Action config`.

Generar valores Base64 independientes para `JWT_SECRET`, `EMAIL_VERIFICATION_SECRET` y `STAFF_INVITATION_SECRET` (al menos 32 bytes aleatorios) y para `CURSOR_SECRET` y `AUDIT_CURSOR_SECRET` (exactamente 32 bytes antes de codificar). La rotación de una clave de cursor invalida las continuaciones de ese servicio. Generar cada valor por separado en una sesión privada sin registro y conservarlo únicamente en su archivo local.

```bash
docker run --rm node:24-bookworm-slim node -e "console.log(require('node:crypto').randomBytes(32).toString('base64'))"
```

Completar también `JWT_ISSUER`. No reutilizar claves de tests ni productivas. Neon Object Storage requiere `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` y `STORAGE_BUCKET` del recurso de desarrollo autorizado. La base SQL local no aísla el bucket: no hacer pruebas mutativas compartidas sin un escenario preparado y autorización. El CI usa dobles S3 y no necesita esas credenciales.

## Arranque habitual

```powershell
./scripts/run.ps1 -Build
./scripts/run.ps1 -Action status
```

El modo predeterminado `dev` incluye Expo. Para trabajar solo con los servicios, añade `-Mode backend` en cada comando. El arranque se realiza en segundo plano. Para seguir los registros usa `-Action logs` y para detener los contenedores, `-Action stop`.

**Cada arranque de desarrollo empieza con datos nuevos.** El lanzador elimina los contenedores y volúmenes anónimos del modo elegido y crea un volumen para PostGIS, otro para auditoría y otro para RabbitMQ. Las cachés de Maven y Node se conservan. Los objetos de un bucket externo quedan fuera de este ciclo.

## Comprobar el arranque

Espera a que `rabbit-init-dev` y `db-seed-dev` terminen con código 0. La [carga SQL](../backend/dev/database/seed.sql) exige un backend saludable y el esquema V1. Expo espera a que termine la carga. La entrega de eventos a auditoría continúa en segundo plano, por lo que el historial puede tardar varios minutos en completarse.

```powershell
Invoke-RestMethod http://localhost:8081/actuator/health/ingestion
Invoke-RestMethod http://localhost:8081/actuator/health/queries
```

El seed crea 10.000 reportes asociados por FK a 9.999 incidencias con UUID independientes y deterministas. Un expediente derivado incluye un reporte tardío. En Parques, el técnico vuelve con otro episodio y se incorpora a la Brigada de jardines. Riego de apoyo está vacío. Ocho expedientes del conjunto provincial muestran asignación individual pendiente, aceptación colectiva, ejecución, retirada, sustitución, resolución, cierre y reapertura. Las nueve asignaciones conservan cuatro trabajos activos. El seed prescinde de fotografías técnicas para evitar referencias a objetos inexistentes. Repetirlo conserva esas filas. Abre el cliente en `http://localhost:8888` e inicia sesión con `demo.citizen@urbanpulse.test` y `demo-password`. También puedes verificar el login en PowerShell sin imprimir el JWT:

```powershell
$login = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/v1/auth/login' -ContentType 'application/json' -Body '{"email":"demo.citizen@urbanpulse.test","password":"demo-password"}'
(Invoke-RestMethod 'http://127.0.0.1:8080/api/v1/users/me' -Headers @{Authorization="Bearer $($login.accessToken)"}).email
Remove-Variable login
```

Mailpit recibe SMTP en el puerto 1025 y muestra los correos en `http://localhost:9999`. Las cuentas de pruebas de frontend mantienen sus UUID y sus pertenencias. Los expedientes de referencia de rendimiento se describen en [fixtures k6](../k6/fixtures/README.md).

En «Mis reportes» el titular puede abrir el detalle y actualizar el historial. Si Docker Desktop tiene poca memoria, detén la aplicación con `./scripts/run.ps1 -Action stop` antes de lanzar las pruebas Java en Docker. Metro utiliza dos procesos de transformación. Si Windows no notifica a Metro un cambio en los archivos montados, reinicia solo el contenedor de Expo con `docker restart urban-pulse-dev-frontend-1` y recarga el navegador cuando esté disponible.

## Auditoría en desarrollo y modos de ensayo

Acceder a Auditoría con `demo.auditor@urbanpulse.test` o `demo.admin@urbanpulse.test`, contraseña local `demo-password`. La API pública de auditoría escucha en 8081, su base en 5433 y RabbitMQ en 5673 con consola en 15673. Los puertos se enlazan a loopback. El aprovisionador crea las colas v1, v2 y de mensajes fallidos. La firma JWT permanece en el backend.

El panel muestra inicialmente las últimas 31 fechas UTC, incluida la actual. Puedes cambiar el intervalo en «Filtros» para consultar otro periodo. Las estadísticas y el registro comparten los filtros. «Siguiente» utiliza el cursor que devuelve el servidor.

Para ensayar con datos sintéticos, consulta los [modos de auditoría e integración](operations.md). Detén el modo anterior para liberar los puertos compartidos.

## Verificación del backend

Los [pasos de verificación desde la raíz](../backend/README.md) reúnen versiones, perfiles, instalación bloqueada, contratos, scripts, Compose, puertos y escenarios de recuperación. Para diagnosticar un arranque, comprobar primero `./scripts/run.ps1 -Action status` y los códigos de salida de `rabbit-init-dev` y `db-seed-dev`. Si falta disponibilidad, distinguir fallo de migración, clave técnica ausente, configuración de cursores, puertos ocupados y dependencia caída. Las [sondas de auditoría](../audit-service/README.md) separan consultas e ingesta.

## Qué comprueban las pruebas de tramitación

`ProcessingMigrationPostgresIT` contrasta instalación limpia, idempotencia e integridad de la Outbox. `DevelopmentSeedPostgresIT` compara dos cargas, sus fechas y contenido de Outbox. `ProcessingPostgresIT` ejercita órdenes concurrentes, rollback, permisos y respuestas HTTP con PostgreSQL y un doble de almacenamiento. `MapPerformancePostgresIT` verifica cardinalidad, tamaño y reutilización del punto por celda. La [medición opcional](design-docs/DD-004-territorio.md#comprobación-del-índice-espacial) separa planes y tiempos del servicio. Los [escenarios k6](../k6/README.md) miden tráfico HTTP sobre un proyecto aislado.

## Verificación de auditoría

Consulta el [ensayo integrado](testing.md#verificación-automática) y el [diagnóstico de disponibilidad y entrega](operations.md).
