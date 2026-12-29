## Título

ADR-002: Neon como proveedor de PostgreSQL

## Estado

Aceptado para PostgreSQL de producción; política local evolucionada por [ADR-016](ADR-016-ci-postgresql-local.md)

## Fecha

2026-10-11

## Ámbito

UrbanPulse

## Contexto

El proyecto universitario necesita un PostgreSQL remoto con coste inicial nulo, sin configurar un servicio propio en Compose para desarrollo. La actividad será esporádica y el sistema deberá poder conectarse desde Spring Boot.

## Opciones consideradas

1. **Neon:** PostgreSQL administrado con cómputo que escala a cero y plan gratuito condicionado a cuotas.
2. **Supabase:** PostgreSQL administrado; posible pausa de proyectos gratuitos por inactividad.
3. **Aiven:** PostgreSQL administrado; otras restricciones del plan gratuito.
4. PostgreSQL con Docker para entornos locales.

## Decisión

Utilizar un proyecto PostgreSQL administrado en Neon. Los clientes web y móvil **no** se conectarán a PostgreSQL; las API de cada servicio son responsables del acceso a sus datos. La cadena JDBC y las credenciales se proporcionarán mediante variables de entorno sin almacenarlas en Git. La decisión sobre desarrollo evolucionó en [ADR-016](ADR-016-ci-postgresql-local.md).

## Consecuencias

**Positivas:** administración simplificada, aislamiento del backend y coste inicial bajo; suspensión/reanudación automática.

**Riesgos:** latencia de arranque después de inactividad, límites de almacenamiento/cómputo/conexiones y dependencia del proveedor. El backend debe manejar desconexiones de forma robusta. El grupo revisará periódicamente las cuotas vigentes.

[Referencia relacionada](../deployment.md).

## Contexto urbano

Para la base independiente de [ADR-020](ADR-020-contexto-urbano-microservicio.md), la [matriz de extensiones de Neon](https://neon.com/docs/extensions/pg-extensions) recoge PostgreSQL 18 con PostGIS 3.6. Verificar `SELECT version(), public.postgis_full_version()` y los permisos efectivos en destino antes del cambio. Usar conexión directa con TLS y el pool acotado de SQLAlchemy. El [pool del proveedor](https://neon.com/docs/connect/connection-pooling) opera por transacción. No se presupone compatibilidad de opciones de sesión ni capacidad del plan sin un ensayo autorizado.
