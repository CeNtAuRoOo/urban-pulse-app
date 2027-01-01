# Despliegue

Las imágenes de [backend](../backend/Dockerfile) y [contexto](../urban-context-service/Dockerfile) se construyen desde sus módulos. La de [auditoría](../audit-service/Dockerfile) se construye desde la raíz para incluir ejemplos de eventos. Las tres API admiten el origen explícito de la SPA mediante CORS. El [Compose](../compose.yaml), Mailpit y los datos sintéticos son de uso local.

## Aplicación web

El [Dockerfile multietapa](../frontend/Dockerfile) instala el lockfile con Node 24, exporta la SPA con Metro y copia los recursos a la [imagen Nginx](../frontend/nginx.conf). Los orígenes públicos se incorporan al JavaScript al construirla. El cliente utiliza el prefijo `/api/v1` en los tres servicios.

```powershell
docker build --build-arg EXPO_PUBLIC_API_URL=https://api.urbanpulse.test --build-arg EXPO_PUBLIC_AUDIT_API_URL=https://audit.urbanpulse.test --build-arg EXPO_PUBLIC_CONTEXT_API_URL=https://context.urbanpulse.test -t urbanpulse-web frontend
```

Sustituye los dominios de ejemplo por los tres orígenes HTTPS públicos, sin credenciales ni parámetros. Si cambia un origen, reconstruye la imagen. Las variables del proceso de Nginx no modifican el paquete. El origen HTTPS de la web debe figurar en `CORS_ALLOWED_ORIGINS` de los servicios Java y `CONTEXT_CORS_ORIGINS` de contexto.

El contenedor escucha en el puerto 8888. En un ensayo local con el puerto libre, `docker run --rm -p 127.0.0.1:8888:8888 urbanpulse-web` permite comprobar la entrega de la SPA. Al abrir o recargar `/reports/new`, `/incidents` y `/audit`, Nginx devuelve `index.html`. Expo Router resuelve la vista y el cliente comprueba la sesión y los permisos. Una ruta inexistente bajo `/assets/` o `/_expo/static/` debe devolver 404. Para probar los recorridos con API locales, sigue el [laboratorio de pruebas](testing.md#laboratorio-en-navegador).

## Instalación y actualización de las bases

Cada servicio tiene su base. Dominio y auditoría usan Flyway y contexto usa Alembic. La versión de los mensajes se gestiona por separado.

| Almacén | Instalación limpia | Privilegios |
| --- | --- | --- |
| [Dominio](../backend/src/main/resources/db/migration) | PostgreSQL 18, PostGIS 3.6 y una única V1. Incluye `audit_outbox`, el rol `AUDITOR` y los índices para duplicados | Instalar PostGIS en `public` o dar al migrador permisos para crearlo. Hibernate valida los mapeos |
| [Auditoría](../audit-service/src/main/resources/db/migration) | PostgreSQL 18 y V1–V4. El registro `audit_events` admite mensajes v1 y v2 con UUIDv7 | Migrador independiente. `audit_writer` necesita CONNECT, USAGE, SELECT e INSERT sobre los recursos del registro |
| [Contexto urbano](../urban-context-service/migrations/versions) | PostgreSQL 18 y PostGIS 3.6 locales. Alembic `0001` en base nueva, esquema `urban_context` | Migrador propietario y roles `context_api` y `context_ingest` con permisos diferenciados |

La V1 municipal consolidada requiere una base vacía. No la apliques sobre el historial anterior ni uses `repair` para ocultar el cambio de checksum. En desarrollo se renuevan las bases de los servicios Java y se conserva la de contexto. El modo manual `integration` usa el proyecto `urban-pulse-integration-context` para separar los volúmenes de la V1 anterior.

Antes de actualizar instalaciones con datos, planifica migraciones incrementales y copias coherentes de las tres bases, mensajes en tránsito, DLQ y objetos privados. Comprueba la restauración en aislamiento. [ADR-006](adr/ADR-006-flyway.md) · [ADR-019](adr/ADR-019-auditoria-integrada.md).

### Orden de activación y comprobación

1. Aprovisionar las cuentas de [auditoría](../audit-service/dev/database) y los [recursos de RabbitMQ](../audit-service/dev/rabbitmq/provision.mjs). Mantener permisos distintos para gestión, productor y consumidor. Comprobar las colas de ambas versiones, DLQ y políticas efectivas.
2. Construir los dos artefactos y contrastar la capacidad de **cada lector** con el productor. El siguiente ejemplo inspecciona etiquetas locales. Comprobar además los contratos y los mensajes pendientes antes de sustituir lectores.

   ```sh
   docker build -t urbanpulse-domain:local backend
   docker build -f audit-service/Dockerfile -t urbanpulse-audit:local .
   node tools/integration/check-images.mjs urbanpulse-domain:local urbanpulse-audit:local
   ```

3. Migrar auditoría, arrancar los consumidores v1/v2 compatibles y comprobar `/actuator/health/ingestion`. Una lectura protegida puede devolver 503 mientras el backend está detenido. El modo independiente con doble y emisor sintético solo verifica al lector.
4. Con el publicador deshabilitado, instalar el esquema municipal. Verificar los dos historiales por separado con `SELECT version, success FROM public.flyway_schema_history ORDER BY installed_rank`. Comprobar las versiones finales, el registro solo en auditoría, las referencias de la Outbox y las restricciones de UUID, reserva y fechas. Validar Hibernate y `/actuator/health/readiness` del backend. Los pools locales de aplicación usan plazos SQL separados de Flyway. En el Compose de desarrollo el dominio comparte usuario SQL con su migrador y auditoría aún recibe la credencial elevada al arrancar. Para otro entorno separar migración y ejecución y comprobar permisos efectivos.
5. Con los lectores preparados, activar `AUDIT_PUBLISHER_ENABLED=true` en el backend. Reabrir las escrituras y comprobar `/actuator/health/queries`, publicación, antigüedad de pendientes, reintentos, consumo y DLQ. Las órdenes que alcanzaron el commit sin publicador permanecen en la Outbox. Contrastar UUID y contenido en ambos almacenes, sin asumir que una confirmación del broker acredita persistencia en destino. Verificar que la lectura respeta el [ámbito vigente](api/README.md#historial-y-registro-general).
6. Si ocurre un fallo, limitar escrituras y detener la publicación incompatible. Conservar pendientes y cuarentena. Resolver la causa y conciliar antes de reanudar. Si resulta imprescindible restaurar, recuperar el conjunto coordinado en aislamiento y comparar el punto de corte y los hechos de ambas bases antes de servir tráfico. Evitar revertir a un lector incapaz de consumir los eventos ya emitidos.
7. Construir `docker build -t urbanpulse-context:local urban-context-service`. Verificar en destino las versiones y la extensión, los roles, cuotas, TLS y el procedimiento de [transición del catálogo](../urban-context-service/README.md#transición-del-catálogo). Utilizar una conexión directa a la base independiente. Ejecutar `alembic upgrade head` y `alembic current --check-heads` con el migrador.
8. Arrancar la API en 8083 y la [ingesta independiente](../urban-context-service/README.md#configuración-y-privilegios) desde la misma imagen con credenciales distintas. Inyectar las variables privadas de `.env.production` por proceso, `CONTEXT_DB_SSLMODE=verify-full` y `CONTEXT_FIXTURES=false`. No trasladar la firma JWT. Verificar `/health/ready`, autorización real, un turno de ingesta con fuentes autorizadas y el catálogo antes de cambiar el origen de Expo. [ADR-020](adr/ADR-020-contexto-urbano-microservicio.md).

El [ensayo automático con imágenes](operations.md) crea desde cero dominio y auditoría con versiones compatibles y publicación activa. El dominio puede adelantarse al lector gracias a la Outbox. La prueba verifica el resultado tras la recuperación y no automatiza la autorización de un archivo previo.

## Almacenamiento y configuración privada

Configurar las variables de la [plantilla del backend](../backend/.env.example) mediante secretos del entorno de despliegue. Separar credenciales y bucket privados de desarrollo y producción. El cliente solicita evidencias a través de la API autenticada. La política de compensación y sus límites se describen en el [diseño de evidencias](design-docs/DD-003-evidencias.md).

## Identidad, correo y operación

Configurar emisor JWT, secretos Base64 independientes para JWT y los dos HMAC, una clave Base64 de 32 bytes para cada servicio de cursores (`CURSOR_SECRET`, `AUDIT_CURSOR_SECRET` y `CONTEXT_CURSOR_SECRET`) y orígenes CORS explícitos. Cada canal interno usa una clave propia de 32 a 1024 caracteres ASCII visibles. Compartir `AUDIT_SERVICE_KEY` o `CONTEXT_SERVICE_KEY` solo entre el dominio y el servicio correspondiente. Mantener el canal interno en red restringida y con TLS. [Plantilla de auditoría](../audit-service/.env.example). Usar HTTPS y el transporte SMTP productivo con autenticación, remitente y TLS adecuados. La captura en Mailpit verifica el transporte local. El envío de correos de verificación e invitaciones se hace después del commit. Un fallo posterior puede requerir reemisión. [Diseño de identidad](design-docs/DD-001-identidad.md).

CI utiliza dobles S3 y PostgreSQL efímero. La preparación productiva incluye comprobar imagen web, migraciones, permisos efectivos, entrega SMTP, controles de acceso al bucket y restauración. El estado de CD, observabilidad y pruebas externas figura en el [registro operativo](pending.md#operación).

## Límites de la configuración local

La [matriz Twelve-Factor](architecture.md#evaluación-twelve-factor) identifica qué se ha comprobado localmente y qué depende del destino. La imagen de Expo fija los tres orígenes públicos durante la exportación. No se inyectan secretos de los servicios ni se publica Swagger UI en Nginx. Excluye del CORS de destino la consola de loopback y las direcciones de desarrollo.

La [caché de estadísticas](adr/ADR-022-analitica-operativa.md) es por proceso. Antes de usar varias réplicas decide si se tolera la antigüedad hasta el TTL y cómo se coordinan cuotas e invalidación. Puede desactivarse. Las APIs Java reservan hasta 20 s por fase de cierre y el Compose municipal permite 30 s de parada. Mide el ciclo completo, especialmente con entregas en curso, antes de fijar la gracia en destino. AWS sigue pendiente.

## Observabilidad en un entorno de destino

[Prometheus y Grafana](observability.md) se han preparado para uso local. No traslades el fichero opcional de Compose, las credenciales de demostración ni el receptor de k6 a un despliegue. Conserva los flujos JSON de consola en INFO y acuerda acceso, rotación, retención y borrado con el operador. Los UUID de diagnóstico pueden permitir vincular actividad.

Antes de habilitar una recogida externa, separa las redes de gestión, protege el transporte con TLS y limita la entrada a los recolectores designados. Bloquea `/actuator/prometheus` y `/metrics` en el ingreso público aunque tengan autorización propia. Mantén 9091 privado. Suministra y rota `URBANPULSE_METRICS_TOKEN` mediante secretos de operación, independiente de JWT, claves internas y acceso a datos. Verifica que una credencial de recogida no abre una ruta de negocio. La indisponibilidad de la monitorización no debe condicionar las sondas funcionales.

El destino necesita una decisión sobre capacidad, persistencia, restauración de paneles, agregación por réplica, permisos, alertas y presupuesto de errores. Conserva la distinción entre pendientes de Outbox, ACK y persistencia en auditoría. Repite las [mediciones](testing.md#observabilidad-y-rendimiento) cuando estén definidos el entorno y la arquitectura final. La prueba local no constituye un despliegue AWS.

## Alcance del ensayo

El [modo `integration`](../scripts/README.md) construye las tres imágenes con dependencias locales. El modo `audit` sustituye la autorización municipal por un doble. El [procedimiento](operations.md) describe sus diferencias y la recuperación de entregas. El proveedor de cómputo, TLS, rotación, copias, alta disponibilidad y retención en un entorno externo requieren validación propia.
