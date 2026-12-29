## Título

ADR-020. Servicio REST de contexto urbano con ingesta independiente

## Estado

Implementado en la rama de la [PR #44](https://github.com/CeNtAuRoOo/urban-pulse-app/pull/44), en revisión. La redacción inicial figuraba como aceptada. El cambio de tecnología y protocolo se documenta aquí sin atribuirle una aprobación previa del equipo.

## Fecha

26/12/2026, revisado el 29/12/2026.

## Ámbito

Catálogo espacial de [ADR-018](ADR-018-catalogo-espacial.md), fuentes municipales, observaciones de AEMET, identidad y acceso desde Expo.

## Contexto

El inventario municipal cambia con independencia de la tramitación de incidencias. La V1 de dominio incluía el catálogo vacío de ADR-018. La primera propuesta de extracción dividía la ingesta Python y la API Java, con REST para Expo y gRPC entre servidores. El cliente gRPC estaba dentro del propio servicio y carecía de consumidor en el dominio. La imagen Java tampoco contenía el proceso Python que debía ejecutar Ofelia.

## Opciones consideradas

Conservar la tabla municipal reduce la operación de bases, pero acopla permisos, migraciones y carga. Una instancia propia exige administrar otro respaldo y permite restaurar el catálogo por separado. PostgreSQL/PostGIS aporta las transformaciones y distancias métricas ya utilizadas. Una base documental obligaría a revisar esas garantías.

Mantener Java y dos protocolos permitiría contratos RPC tipados a costa de dos cadenas de autorización, herramientas, imágenes y pruebas. Un único paquete Python comparte validación, migraciones y tratamiento de fuentes entre procesos. REST conserva el transporte de Expo y permite otro consumidor futuro. El [DD-005](../design-docs/DD-005-contexto-urbano.md) compara también ConnectRPC y las opciones de planificación. No se dispone de una comparación de latencias.

## Decisión

- [urban-context-service](../../urban-context-service/README.md) expone [REST](../api/urban-context-service/openapi.json) en el puerto local 8083. Expo consulta directamente el catálogo. Las asociaciones previstas en DD-006 no generan llamadas del backend.
- El dominio autoriza cada petición mediante [su canal interno](../api/internal/openapi.yaml), el Bearer original y una clave técnica distinta de la de auditoría. El servicio recibe el sujeto para el cursor. Sin decisión verificable devuelve 503. La firma JWT queda en el dominio.
- Alembic gestiona la base propia. Una unidad de ingesta separada de FastAPI utiliza la misma imagen, reserva cada conjunto y publica una versión completa o conserva la anterior. Puede funcionar durante una caída de identidad.
- El tiempo se consulta por estación bajo demanda. La última sincronización válida gobierna la caché. La reserva temporal, los reintentos limitados y el circuito por estación protegen las consultas. El histórico válido se devuelve con indicación de antigüedad y fallo cuando corresponde.

## Consecuencias

Se mantienen el WKT métrico, los límites, la privacidad y el cursor del catálogo. La extracción cambia el origen y anula continuaciones anteriores. La identidad numérica permanece dentro de una base de contexto. La [V1 consolidada](ADR-006-flyway.md) elimina la definición del catálogo anterior antes del primer despliegue. La [transición](../../urban-context-service/README.md#transición-del-catálogo) requiere bases nuevas. Duplicados sigue usando PostGIS sobre reportes e incidencias. [Pendientes](../pending.md#f06).
