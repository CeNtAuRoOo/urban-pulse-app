# Desarrollo local

Usa PowerShell 7 y Docker con contenedores Linux y Compose v2. Los [comandos del proyecto](../scripts/README.md) ejecutan las aplicaciones dentro de Docker. Para el trabajo diario se montan el código fuente y las cachés. Las imágenes optimizadas se usan en los ensayos de integración.

## Configuración privada

Cada componente tiene su propia plantilla vacía. Desde la raíz, crea las copias de desarrollo que falten y completa los campos antes de arrancar.

```powershell
foreach ($service in 'backend', 'audit-service', 'urban-context-service', 'frontend') {
    if (!(Test-Path "$service/.env.development")) {
        Copy-Item "$service/.env.example" "$service/.env.development"
    }
}
```

| Servicio | Configuración en Docker |
| --- | --- |
| [Backend](../backend/.env.example) | `SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/urban-pulse` y usuario `urbanpulse`. Elige la contraseña que usarán el backend, PostGIS y el seed. Activa `AUDIT_PUBLISHER_ENABLED=true`. El usuario `audit_producer` necesita su propia contraseña |
| [Auditoría](../audit-service/.env.example) | `AUDIT_DB_URL=jdbc:postgresql://audit-postgres:5432/audit`, escritor `audit_writer` y migrador `audit_owner`. Usa contraseñas distintas. Configura `BACKEND_BASE_URL=http://backend:8080` y el usuario `audit_consumer` con su contraseña |
| Ambos servidores Java | `RABBITMQ_HOST=rabbitmq`, `CORS_ALLOWED_ORIGINS=http://localhost:8888` e idéntica `AUDIT_SERVICE_KEY` de 32 a 1024 caracteres ASCII visibles. El aprovisionador crea las cuentas de publicación y consumo. Cada servicio define en sus propiedades el puerto 5672 y el vhost `urbanpulse` |
| Correo del backend | `MAIL_HOST=mailpit`, `MAIL_PORT=1025`, `MAIL_SMTP_AUTH=false`, `MAIL_STARTTLS=false` y un remitente en `MAIL_FROM`. Solo el usuario y la contraseña de Mailpit admiten valores vacíos |
| [Contexto](../urban-context-service/.env.example) | Tres contraseñas independientes para propietario, API e ingesta. Define `CONTEXT_SERVICE_KEY` solo en esta plantilla privada. Compose la inyecta también en el backend. Usa 32 a 1024 caracteres ASCII visibles distintos de la clave de auditoría. Mantén `CONTEXT_BACKEND_URL=http://backend:8080` y `CONTEXT_CORS_ORIGINS=http://localhost:8888` |
| [Expo](../frontend/.env.example) | `EXPO_PUBLIC_API_URL=http://localhost:8080`, `EXPO_PUBLIC_AUDIT_API_URL=http://localhost:8081` y `EXPO_PUBLIC_CONTEXT_API_URL=http://localhost:8083`. El navegador usa los puertos publicados. Expo integra estas URL públicas en el cliente |

### Procedencia de la configuración

- En `dev` y `backend` se cargan los archivos privados de desarrollo de los tres servidores. Solo `dev` necesita también el de Expo. El lanzador comprueba cada plantilla por separado antes de renovar los datos. En [contexto](../urban-context-service/README.md#configuración-y-privilegios), completa los tiempos y límites indicados en la plantilla. La clave AEMET y la selección de fuentes pueden quedar vacías.
- [compose.env](../scripts/env/compose.env) contiene los parámetros de infraestructura y la cuenta sintética de administración del broker. Solo RabbitMQ y su aprovisionador reciben las credenciales de administración.
- `audit` usa [audit.independent.env](../scripts/env/audit.independent.env) con un doble HTTP de autorización y un emisor sintético. Compose también lee los parámetros sintéticos de PostGIS al interpolar el documento. No se inicia el backend.
- `integration` y el laboratorio usan [backend.integration.env](../scripts/env/backend.integration.env) y [audit.integration.env](../scripts/env/audit.integration.env). El almacenamiento de imágenes está inactivo. [frontend.test.env](../scripts/env/frontend.test.env) aporta los orígenes para la demostración web y las cuentas sintéticas para las pruebas de Node. Solo los tres orígenes pasan a Expo. La cuenta de demostración utiliza la contraseña del seed. Los archivos `*.local.env` quedan fuera de Git y los lanzadores no los cargan.
- `integration` usa el proyecto `urban-pulse-integration-context` y añade [urban-context-service.integration.env](../scripts/env/urban-context-service.integration.env). Publica el conjunto sintético `demo` sin contactar con Málaga ni AEMET. El laboratorio específico de mensajería y k6 sigue aislando dominio y auditoría.
- Las pruebas Java tienen su propio `application-test.properties` en [backend](../backend/src/test/resources/application-test.properties) y [auditoría](../audit-service/src/test/resources/application-test.properties). Consulta la [estrategia de pruebas](testing.md).

Los archivos privados `.env.production` conservan `#####` donde falta proveedor o destino. Ningún modo de ejecución ni prueba los carga. Compose se usa exclusivamente en local. Evita exportar variables de otros entornos en la misma terminal. Para revisar el modelo sin imprimir secretos usa `./scripts/run.ps1 -Action config`.

Generar valores Base64 independientes para `JWT_SECRET`, `EMAIL_VERIFICATION_SECRET` y `STAFF_INVITATION_SECRET` (al menos 32 bytes aleatorios) y para `CURSOR_SECRET`, `AUDIT_CURSOR_SECRET` y `CONTEXT_CURSOR_SECRET` (exactamente 32 bytes antes de codificar). La rotación de una clave de cursor invalida las continuaciones de ese servicio. Generar cada valor por separado en una sesión privada sin registro y conservarlo únicamente en su archivo local.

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

**Cada arranque renueva los datos de dominio, auditoría y RabbitMQ.** El volumen con nombre `context-data` de cada proyecto conserva el catálogo independiente. El lanzador elimina los contenedores y volúmenes anónimos del modo elegido y crea un volumen para PostGIS, otro para auditoría y otro para RabbitMQ. Se conservan las cachés de Maven. Docker reutiliza la capa de instalación de Node mientras no cambien los archivos de dependencias. Al modificar `package.json` o su lockfile, reconstruye la imagen con `-Build`. La imagen aporta `/app/node_modules` para evitar que un volumen anterior oculte el SDK instalado. Los objetos de un bucket externo quedan fuera de este ciclo.

### Diagnóstico durante el desarrollo

Los registros JSON están disponibles en INFO aun sin visores. Añade `-Observability` al arranque del modo elegido para habilitar [Grafana y Prometheus](observability.md#arranque-reproducible). Los puertos de consulta predeterminados son `127.0.0.1:3000` y `127.0.0.1:9090`. El script genera la clave de recogida sin exigir cambios en archivos privados. Los nuevos parámetros de nivel de Java y el ajuste específico de ingesta son opcionales.

Para investigar datos sintéticos sin renovar el entorno de desarrollo, libera antes los puertos compartidos y usa `./scripts/run.ps1 -Mode integration -Build -Seed -Observability -LogLevel DEBUG`. Consulta `./scripts/run.ps1 -Mode integration -Action logs -Service urban-context-service -NoFollow`. Vuelve a INFO en el siguiente arranque o detén el proyecto con `./scripts/run.ps1 -Mode integration -Action stop`. [Selección de niveles por proceso y filtros](observability.md#registros-json).

Los volúmenes de los visores son independientes del catálogo y de los datos de demostración. La [carga monitorizada](../k6/README.md#monitorización-en-directo) crea su propio proyecto y sus propios puertos. No copies credenciales, URL de recogida ni parámetros de servidor al cliente Expo.

## Comprobar el arranque

Espera a que `context-migrate`, `rabbit-init-dev` y `db-seed-dev` terminen con código 0. La [carga SQL](../backend/dev/database/seed.sql) exige un backend saludable y el esquema V1. Expo espera a que termine la carga. La entrega de eventos a auditoría continúa en segundo plano, por lo que el historial puede tardar varios minutos en completarse.

```powershell
Invoke-RestMethod http://localhost:8083/health/ready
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

Si Docker Desktop tiene poca memoria, detén la aplicación con `./scripts/run.ps1 -Action stop` antes de lanzar las pruebas Java en Docker. Metro utiliza dos procesos de transformación. Si Windows no notifica a Metro un cambio en los archivos montados, reinicia solo el contenedor de Expo con `docker restart urban-pulse-dev-frontend-1` y recarga el navegador cuando esté disponible.

## Recorridos del cliente

Abre [UrbanPulse](http://localhost:8888) cuando haya terminado el seed. La cuenta conserva todos sus permisos. El inicio prioriza «Panel municipal» para el personal operativo, después «Auditoría» y finalmente «Mis reportes». La barra lateral o «Menú» permite cambiar de ámbito. «Mi perfil» reúne el nombre, las pertenencias, el canje de invitaciones, la contraseña y la actualización de permisos.

| Cuenta del seed | Recorrido |
| --- | --- |
| `demo.citizen@urbanpulse.test` | Envía un reporte con un punto del mapa, coordenadas o ubicación del dispositivo. En el detalle puedes corregirlo mientras siga sin revisar, responder a una solicitud de información y consultar el historial. Las fotos se añaden después del alta. |
| `demo.operator@urbanpulse.test` | Busca el reporte en «Revisar reportes». Comprueba los posibles duplicados y revisa el contenido. Tras la primera validación, abre la incidencia, fija la prioridad y derívala a Mantenimiento. |
| `demo.coordinator@urbanpulse.test` | Desde «Mi departamento» asigna el trabajo a una persona elegible o a un equipo. En «Departamentos» puedes consultar el personal y gestionar equipos de la unidad. |
| `demo.technician@urbanpulse.test` | En «Mi trabajo» acepta la asignación, inicia la intervención, añade un comentario interno y registra la resolución. Al terminar el trabajo puedes perder el acceso al expediente. |
| `demo.admin@urbanpulse.test` | Supervisa la resolución y el cierre. Consulta usuarios, invitaciones, catálogos y pertenencias. Los códigos de verificación e invitación llegan a Mailpit. |
| `demo.auditor@urbanpulse.test` | Consulta eventos, detalle y estadísticas de auditoría. El historial individual requiere además permiso de lectura sobre el reporte. |

En «Panel municipal», elige «Filtros» y confirma la selección para actualizar indicadores, mapa y expedientes. Las fechas son de alta en Madrid. Cambia la distribución entre estado, categoría, prioridad y departamento o despliega las cifras diarias. El zoom afecta al mapa. Ordena el listado y abre un expediente para continuar la tramitación. El técnico sin trabajo vigente puede encontrar el panel vacío. «Actualizar» vuelve a consultar y conserva la hora de cálculo si el agregado sigue vigente. Véanse las [fórmulas](design-docs/DD-007-dashboard-municipal.md#indicadores), la [configuración de caché](observability.md#caché-del-panel-municipal) y la [consola Swagger](../tools/openapi/README.md#probar-las-tres-api-con-swagger-ui).

En «Mapa de incidencias» acerca las agrupaciones o explora la lista equivalente. Los símbolos distinguen puntos exactos y aproximados. La ficha solo enlaza al expediente si la API lo permite. El callejero es opcional. En «Activos urbanos» puedes buscar por origen o por proximidad. Por defecto el catálogo nuevo está vacío en desarrollo. Para ensayar sin descargas, selecciona `CONTEXT_SOURCES=demo` y `CONTEXT_FIXTURES=true` en un proyecto desechable y deja `CONTEXT_AEMET_KEY` vacía. Con la pila iniciada, `./scripts/run.ps1 -Action ingest` fuerza una pasada sobre la selección configurada. Consulta la [política de fuentes](../urban-context-service/README.md#publicación-municipal) antes de activar fuentes reales.

Para comprobar estos recorridos sin configurar proveedores, utiliza el [laboratorio del cliente](testing.md#cliente-expo). Las URL de loopback del laboratorio son para el navegador local. En un teléfono cada `localhost` se refiere al propio dispositivo. Una prueba nativa requiere orígenes de las tres API accesibles desde ese dispositivo y un entorno de prueba autorizado. Los comandos de exportación solo comprueban el empaquetado.

La [configuración de Expo](../frontend/app.json) usa `es.grupo18.urbanpulse` como identificador de aplicación para Android e iOS. Se ha elegido para el desarrollo, siguiendo el espacio de nombres del proyecto. Antes de distribuir una compilación, confirma su disponibilidad y configura la firma en cada plataforma. La ubicación se solicita en primer plano al pulsar el control correspondiente. También se puede elegir el punto en el mapa o escribir las coordenadas.

## Auditoría en desarrollo y modos de ensayo

Acceder a Auditoría con `demo.auditor@urbanpulse.test` o `demo.admin@urbanpulse.test`, contraseña local `demo-password`. La API pública de auditoría escucha en 8081, su base en 5433 y RabbitMQ en 5673 con consola en 15673. Los puertos se enlazan a loopback. El aprovisionador crea las colas v1, v2 y de mensajes fallidos. La firma JWT permanece en el backend.

El panel de auditoría muestra inicialmente las últimas 31 fechas UTC, incluida la actual. Las filas de eventos, el detalle y los agregados diarios de auditoría usan UTC. Las bandejas de reportes e incidencias muestran y filtran por los días de la zona local del dispositivo. Puedes cambiar las fechas y acotar las horas UTC en «Más filtros». El registro admite consultas más amplias. Para las estadísticas se necesitan ambas fechas y un máximo de 31 días inclusivos. «Siguiente» utiliza el cursor que devuelve el servidor.

Para ensayar con datos sintéticos, consulta los [modos de auditoría e integración](operations.md). Detén el modo anterior para liberar los puertos compartidos.

## Verificación del backend

Los [pasos de verificación desde la raíz](../backend/README.md) reúnen versiones, perfiles, instalación bloqueada, contratos, scripts, Compose, puertos y escenarios de recuperación. Para diagnosticar un arranque, comprobar primero `./scripts/run.ps1 -Action status` y los códigos de salida de `rabbit-init-dev` y `db-seed-dev`. Si falta disponibilidad, distinguir fallo de migración, clave técnica ausente, configuración de cursores, puertos ocupados y dependencia caída. Las [sondas de auditoría](../audit-service/README.md) separan consultas e ingesta.

## Qué comprueban las pruebas de tramitación

`ProcessingMigrationPostgresIT` contrasta instalación limpia, idempotencia e integridad de la Outbox. `DevelopmentSeedPostgresIT` compara dos cargas, sus fechas y contenido de Outbox. `ProcessingPostgresIT` ejercita órdenes concurrentes, rollback, permisos y respuestas HTTP con PostgreSQL y un doble de almacenamiento. `MapPerformancePostgresIT` verifica cardinalidad, tamaño y reutilización del punto por celda. La [medición opcional](design-docs/DD-004-territorio.md#comprobación-del-índice-espacial) separa planes y tiempos del servicio. Los [escenarios k6](../k6/README.md) miden tráfico HTTP sobre un proyecto aislado.

## Verificación de auditoría

Consulta el [ensayo integrado](testing.md#verificación-automática) y el [diagnóstico de disponibilidad y entrega](operations.md).
