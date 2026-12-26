## Título

ADR-020. Microservicio independiente de contexto urbano

## Estado

Aceptado

## Fecha

26/12/2026

## Ámbito

Contexto urbano, extracción del monolito, API REST y gRPC, persistencia y AEMET.

## Contexto

El módulo `urban_context` vive en el backend principal y comparte su base. Su ciclo de actualización difiere del de incidencias. El DD-005 §2 lo identifica como candidato a microservicio propio, con base independiente, ingesta periódica e integración con AEMET. El monolito seguirá necesitando PostGIS para duplicados.

## Opciones consideradas

Mantener `urban_context` dentro del backend (menor operación, ciclo de vida acoplado). Extraerlo como microservicio con base propia (aislamiento del ciclo, más operación). Mantener la base compartida y solo separar el proceso (menos aislamiento). El DD-005 §6 descarta la reubicación a MongoDB y la simplicidad de una sola interfaz.

## Decisión

Crear el microservicio `urban-context` con base PostgreSQL/PostGIS propia, esquema `urban_context`, migraciones Flyway y tres tablas: `datasets`, `contexto_urbano` (entidad `Feature`) y `observations` (AEMET). Exponer REST `/api/v1/urban-context/*` para el frontend y gRPC `UrbanContextService` para el backend. La ingesta sigue siendo un proceso Python externo. AEMET se consume **on-demand** al peticionar, con caché TTL por estación y conservación de la última versión válida ante fallo del proveedor. La extracción usa `@Table(schema = "urban_context")` para no depender de `hibernate.default_schema`. La seguridad es JWT HMAC compartido con el emisor: REST vía Spring Security OAuth2 Resource Server y gRPC vía `GrpcJwtInterceptor`.

## Consecuencias

El backend pasa a ser cliente gRPC del nuevo servicio. Los identificadores locales existentes no garantizan estabilidad entre ingestas (Q-7). La ingesta Python de barrios, distritos y conjuntos municipales sigue siendo un proceso pendiente. La rotación de `JWT_SECRET` debe coordinarse con el emisor. El puerto gRPC (9090) no es HTTP; no debe sondearse con `curl`. [DD-005](../design-docs/DD-005-contexto-urbano.md) · [Registro de pendientes](../pending.md).