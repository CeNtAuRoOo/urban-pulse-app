## Título

ADR-006: Migraciones PostgreSQL mediante Flyway

## Estado

Aceptado. La consolidación previa se autorizó el 16/11/2026.

## Fecha

No consta fecha original.

## Ámbito

Migraciones PostgreSQL mediante Flyway

## Contexto

El monolito necesita reproducir tablas, restricciones y funciones en PostgreSQL desde una base vacía y detectar diferencias de historial.

## Opciones consideradas

DDL automático de Hibernate, scripts manuales y migraciones SQL versionadas. La validación de mapeos complementa la aplicación ordenada de SQL.

## Decisión

El proyecto aún no está desplegado. La [V1 municipal](../../backend/src/main/resources/db/migration/V1__initial_schema.sql) instala en una base vacía la organización, los reportes, las incidencias, el ciclo de trabajo, las evidencias, los índices geográficos de duplicados y la Outbox. Hibernate comprueba los mapeos con `validate`. El registro de lectura pertenece exclusivamente a la base de auditoría, que conserva su numeración V1–V4.

La consolidación de V1 modifica su checksum. Solo se pueden recrear las bases desechables de desarrollo y pruebas. Cuando haya datos que conservar, los cambios se incorporarán mediante migraciones nuevas.

## Consecuencias

Las migraciones aplicadas en destinos que deban conservarse requieren evolución compatible y respaldo. No se debe reparar el historial para ocultar diferencias ni habilitar outOfOrder para resolver colisiones entre ramas. [Desarrollo](../development.md) · [Despliegue](../deployment.md).

## Alcance tras la extracción

Dominio y auditoría conservan sus historiales Flyway. El [servicio Python](ADR-020-contexto-urbano-microservicio.md) utiliza exclusivamente Alembic sobre una base independiente. Antes del primer despliegue se retira de la V1 municipal el esquema `cartografia` con la tabla de activos y sus índices. No existen datos de producción que trasladar. La [instalación](../../urban-context-service/README.md#transición-del-catálogo) parte de bases vacías y conserva PostGIS en el dominio para duplicados.
