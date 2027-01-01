## Título

ADR-018. Catálogo espacial consultable de activos urbanos

## Estado

Aceptado

## Fecha

17/11/2026

## Ámbito

Contexto urbano, instalación de PostGIS y API de lectura.

## Contexto

Se necesita consultar activos por origen y radio con geometrías heterogéneas.

## Opciones consideradas

El modelo de puntos con UUID limita geometrías y altera el identificador del contrato. PostGIS aporta transformación de CRS y distancias métricas. Las funciones nativas provinciales permanecen en Mapas.

## Decisión original

Guardar los activos en cartografia.contexto_urbano, con ID numérico, geometría EPSG:25830 e índices espacial y por origen. El cliente envía WGS84 y recibe WKT métrico. Los usuarios verificados recorren el catálogo por cursor con ID ascendente. La búsqueda espacial se limita a las 500 coincidencias más próximas y comunica si hay más. En ambos casos se seleccionan exclusivamente los campos públicos. [Contrato y combinaciones](../api/README.md#activos-urbanos).

## Consecuencias

En la decisión original PostGIS pasó a ser requisito de instalación del monolito. Un cambio de ID o representación requiere coordinar consumidores. El catálogo empieza vacío. [Diseño territorial](../design-docs/DD-004-territorio.md) · [Evolución](ADR-020-contexto-urbano-microservicio.md).

## Evolución integrada con ADR-020

[ADR-020](ADR-020-contexto-urbano-microservicio.md) traslada el catálogo a `urban_context.features` en la base de contexto, con REST en un origen propio y autorización delegada. Mantiene geometría completa, identificadores numéricos, orden, cursor y límite de proximidad. La [V1 municipal consolidada](ADR-006-flyway.md) deja de crear el catálogo antes del primer despliegue. Los identificadores y cursores anteriores no se reutilizan en la [instalación nueva](../../urban-context-service/README.md#transición-del-catálogo).
