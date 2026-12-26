# Despliegue

Las imágenes de despliegue se construyen desde [backend](../backend/Dockerfile) y [auditoría](../audit-service/Dockerfile), la primera con contexto en el módulo y la segunda desde la raíz para incluir los ejemplos de eventos en las pruebas de compilación. El cliente web se exporta como SPA y se sirve con Nginx. Las dos API deben admitir el origen público de la web mediante CORS. El [Compose](../compose.yaml), Mailpit y el dataset sintético pertenecen exclusivamente al desarrollo.

## Aplicación web

El [Dockerfile multietapa](../frontend/Dockerfile) instala el lockfile con Node 24, exporta la SPA con Metro y copia los recursos a la [imagen Nginx](../frontend/nginx.conf). Los orígenes públicos se incorporan al JavaScript al construirla. El cliente utiliza el prefijo `/api/v1` en ambos servicios.

```powershell
docker build --build-arg EXPO_PUBLIC_API_URL=https://api.urbanpulse.test --build-arg EXPO_PUBLIC_AUDIT_API_URL=https://audit.urbanpulse.test -t urbanpulse-web frontend
```

Sustituye los dominios de ejemplo por los dos orígenes HTTPS públicos, sin credenciales ni parámetros. Si cambia un origen, reconstruye la imagen. Las variables del proceso de Nginx no modifican el paquete. El origen HTTPS de la web debe figurar en `CORS_ALLOWED_ORIGINS` de ambos servicios.

El contenedor escucha en el puerto 8888. En un ensayo local con el puerto libre, `docker run --rm -p 127.0.0.1:8888:8888 urbanpulse-web` permite comprobar la entrega de la SPA. Al abrir o recargar `/reports/new`, `/incidents` y `/audit`, Nginx devuelve `index.html`. Expo Router resuelve la vista y el cliente comprueba la sesión y los permisos. Una ruta inexistente bajo `/assets/` o `/_expo/static/` debe devolver 404. Para probar los recorridos con API locales, sigue el [laboratorio de pruebas](testing.md#laboratorio-en-navegador).

## Instalación y actualización de las bases

Los dos servicios tienen bases e historiales Flyway independientes. La versión de los mensajes se gestiona por separado.

| Almacén | Instalación limpia | Privilegios |
| --- | --- | --- |
| [Dominio](../backend/src/main/resources/db/migration) | PostgreSQL 18, PostGIS 3.6 y una única V1. Incluye `audit_outbox`, el rol `AUDITOR` y `cartografia` | Crear la extensión en `public` y el esquema espacial, o prepararlos con los permisos adecuados. Hibernate valida los mapeos |
| [Auditoría](../audit-service/src/main/resources/db/migration) | PostgreSQL 18 y V1–V4. El registro `audit_events` admite mensajes v1 y v2 con UUIDv7 | Migrador independiente. `audit_writer` necesita CONNECT, USAGE, SELECT e INSERT sobre los recursos del registro |
| [Contexto urbano](../urban-context/src/main/resources/db/migration) | PostgreSQL 18 y PostGIS 3.6, esquema `urban_context`, V0–V2. `observations` con restricciones AEMET | Migrador propio; `urban-context` escribe y lee. |

La V1 municipal consolidada requiere una base vacía. No la apliques sobre el historial anterior ni uses `repair` para ocultar el cambio de checksum. La ejecución local renueva las bases de desarrollo. El modo manual `integration` usa un proyecto separado para conservar los volúmenes anteriores sin reutilizarlos.

Antes de actualizar instalaciones con datos, planifica migraciones incrementales y copias coherentes de ambas bases, mensajes en tránsito, DLQ y objetos privados. Comprueba la restauración en aislamiento. [ADR-006](adr/ADR-006-flyway.md) · [ADR-019](adr/ADR-019-auditoria-integrada.md).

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
7. Desplegar `urban-context` con su `JWT_SECRET` y `AEMET_API_KEY` (si AEMET está activo). Comprobar `/actuator/health` en 8082 y el servicio gRPC en 9090. Adaptar el backend como cliente gRPC. [ADR-020](adr/ADR-020-contexto-urbano-microservicio.md).

El [ensayo automático con imágenes](operations.md) crea desde cero ambos servicios con versiones compatibles y publicación activa. El dominio puede adelantarse al lector gracias a la Outbox. La prueba verifica el resultado tras la recuperación y no automatiza la autorización de un archivo previo.

## Almacenamiento y configuración privada

Configurar las variables de la [plantilla del backend](../backend/.env.example) mediante secretos del entorno de despliegue. Separar credenciales y bucket privados de desarrollo y producción. El cliente solicita evidencias a través de la API autenticada. La política de compensación y sus límites se describen en el [diseño de evidencias](design-docs/DD-003-evidencias.md).

## Identidad, correo y operación

Configurar emisor JWT, secretos Base64 independientes para JWT y los dos HMAC, una clave Base64 de 32 bytes para cada servicio de cursores (`CURSOR_SECRET` y `AUDIT_CURSOR_SECRET`) y orígenes CORS explícitos. El intercambio interno usa una credencial técnica independiente de 32 a 1024 caracteres ASCII visibles, idéntica en ambos servicios. Mantener el canal interno en red restringida y con TLS. [Plantilla de auditoría](../audit-service/.env.example). Usar HTTPS y el transporte SMTP productivo con autenticación, remitente y TLS adecuados. La captura en Mailpit verifica el transporte local. El envío de correos de verificación e invitaciones se hace después del commit. Un fallo posterior puede requerir reemisión. [Diseño de identidad](design-docs/DD-001-identidad.md).

CI utiliza dobles S3 y PostgreSQL efímero. La preparación productiva incluye comprobar imagen web, migraciones, permisos efectivos, entrega SMTP, controles de acceso al bucket y restauración. El estado de CD, observabilidad y pruebas externas figura en el [registro operativo](pending.md#operación).

## Alcance del ensayo

El [modo `integration`](../scripts/README.md) construye las dos imágenes con dependencias locales. El modo `audit` sustituye la autorización municipal por un doble. El [procedimiento](operations.md) describe sus diferencias y la recuperación de entregas. El proveedor de cómputo, TLS, rotación, copias, alta disponibilidad y retención en un entorno externo requieren validación propia.
