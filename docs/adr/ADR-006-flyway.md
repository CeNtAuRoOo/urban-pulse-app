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

Hasta el primer despliegue, Flyway instala todo el esquema desde cero con [V1\_\_initial_schema.sql](../../backend/src/main/resources/db/migration/V1__initial_schema.sql). La migración incluye la organización municipal, el ciclo de trabajo, los comentarios y las evidencias. Hibernate comprueba los mapeos con `validate`.

Consolidar cambios en V1 modifica su checksum. Solo se pueden recrear las bases desechables de desarrollo y pruebas. A partir del primer despliegue, se conserva la versión aplicada y cada cambio se incorpora mediante una migración nueva.

## Consecuencias

Las migraciones aplicadas en destinos que deban conservarse requieren evolución compatible y respaldo. No se debe reparar el historial para ocultar diferencias ni habilitar outOfOrder para resolver colisiones entre ramas. [Desarrollo](../development.md) · [Despliegue](../deployment.md).
