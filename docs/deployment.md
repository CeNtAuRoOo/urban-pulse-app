# Despliegue

La imagen productiva del backend se construye con [Dockerfile](../backend/Dockerfile). El cliente web se exporta como SPA y se sirve con Nginx. La API y su origen CORS deben configurarse para las URL públicas de ese entorno. El [Compose](../compose.yaml), Mailpit y el dataset sintético pertenecen exclusivamente al desarrollo.

El contrato 0.10.0 conserva el prefijo /api/v1 y cambia el contrato de reportes. La exportación web del cliente actual verifica la compilación. La adaptación de sus rutas, estados y permisos y la de los escenarios k6 deben completarse antes de validar el despliegue conjunto.

## PostgreSQL y almacenamiento

Preparar PostgreSQL 18 con PostGIS disponible en `public` y permisos para crear el esquema `cartografia` y la extensión, o preinstalarla con el administrador. La instalación inicial requiere una base vacía. Flyway aplica únicamente V1 y después Hibernate valida los mapeos. Si ya hay datos que conservar, comprobar el historial y los respaldos y preparar una transición específica antes de conectar la aplicación. [ADR de migraciones](adr/ADR-006-flyway.md).

Configurar las variables de la [plantilla del backend](../backend/.env.example) mediante secretos del entorno de despliegue. Separar credenciales y bucket privados de desarrollo y producción. El cliente solicita evidencias a través de la API autenticada. La política de compensación y sus límites se describen en el [diseño de evidencias](design-docs/DD-003-evidencias.md).

## Identidad, correo y operación

Configurar emisor JWT, tres secretos Base64 independientes y orígenes CORS explícitos. Usar HTTPS y el transporte SMTP productivo con autenticación, remitente y TLS adecuados. La captura en Mailpit verifica el transporte local. El envío de correos de verificación e invitaciones se hace después del commit. Un fallo posterior puede requerir reemisión. [Diseño de identidad](design-docs/DD-001-identidad.md).

CI utiliza dobles S3 y PostgreSQL efímero. La preparación productiva incluye comprobar imagen web, migraciones, permisos efectivos, entrega SMTP, controles de acceso al bucket y restauración. El estado de CD, observabilidad y pruebas externas figura en el [registro operativo](pending.md#operación).

## Despliegue de auditoría en desarrollo

[Compose integrado](../compose.audit-integration.yaml) es un ensayo local. Aprovisionar las dos colas y la DLQ; migrar primero Audit Service y habilitar el consumidor v2. Aplicar V2 a V4 del backend con Flyway (detener primero los escritores antiguos y verificar el archivo si hay registros locales) y activar el publicador en el entorno integrado. No revertir el esquema con eventos pendientes. Supervisar antigüedad, reintentos y DLQ; un ACK no acredita persistencia en destino. Separar credenciales de productor, consumidor, BD y autorización interna. TLS, alta disponibilidad, retención y copia de seguridad requieren un plan de operación fuera de este entorno. [Procedimiento](../audit-service/docs/integration.md).

La imagen web estática requiere los dos orígenes en la construcción: `docker build --build-arg EXPO_PUBLIC_API_URL=https://api.urbanpulse.test --build-arg EXPO_PUBLIC_AUDIT_API_URL=https://audit.urbanpulse.test -t urbanpulse-web frontend`. Sustituir estos dominios de ejemplo por los públicos. El origen HTTPS de la web debe figurar en CORS_ALLOWED_ORIGINS de ambas API. Cambiar variables al iniciar nginx no modifica el bundle.
