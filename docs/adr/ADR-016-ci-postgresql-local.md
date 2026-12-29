## Título

ADR-016: CI y PostgreSQL local para desarrollo con Docker Compose

## Estado

Aceptado e implementado

## Fecha

2026-11-14

## Ámbito

desarrollo y validación automática; despliegue productivo fuera de alcance

## Contexto

Los desarrolladores necesitan ensayar migraciones y pruebas sin interferir en el historial de una base compartida.

## Opciones consideradas

Una BD remota compartida mezcla los historiales. Testcontainers aísla las suites. Un único Compose local permite además desarrollar y probar el circuito HTTP y correo.

## Decisión

Desarrollo usa PostgreSQL local y Mailpit. Esta decisión evoluciona el uso inicial de Neon descrito en [ADR-002](ADR-002-neon-postgresql.md). El backend espera a PostGIS. El seed comprueba la salud del backend y el esquema V1 antes de cargar los datos. El cliente espera a que termine la carga.

En `dev` y `backend` cada arranque con [run.ps1](../../scripts/run.ps1) renueva por separado los volúmenes de PostGIS, auditoría y RabbitMQ. Así se puede repetir la demostración desde los mismos datos iniciales. Se conservan las cachés de Maven y Node y el volumen independiente del catálogo de [contexto](ADR-020-contexto-urbano-microservicio.md). En el cliente, Docker reutiliza la capa de instalación de la imagen según el lockfile. La actualización a Expo 58 retiró el montaje persistente de `node_modules` que podía ocultar una reconstrucción.

Las comprobaciones de integración y k6 se ejecutan en proyectos desechables distintos con volúmenes separados. La CI comprueba también generación de contratos y las imágenes de despliegue de los servicios Java. El trabajo `context` construye la imagen Python, comprueba el contrato y ejecuta pytest y Alembic en PostGIS desechable. Las pruebas que interrumpen dependencias o alteran estados de entrega se limitan a esos recursos aislados. [Configuración por entorno](../development.md) · [Pruebas locales](../../backend/README.md).

## Consecuencias

Separar datos locales y producción evita conceder acceso SQL remoto a CI. Los datos y las colas ocupan disco hasta que el responsable decida retirarlos. El bucket sigue siendo externo. [Operación local](../development.md).
