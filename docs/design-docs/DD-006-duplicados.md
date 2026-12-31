# DD-006 — Asociación de incidencias con activos del contexto urbano

| Metadato                | Valor                                                                                                                                                                                                                 |
| ----------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Estado                  | Borrador, pendiente de validación                                                                                                                                                                                     |
| Autoría                 | Grupo 18 — Nicolai Pirela                                                                                                                                                                                             |
| Fecha / última revisión | 2026-11-30                                                                                                                                                                                                            |
| Iteración               | Iteración 2 — Asociación de incidencias con activos urbanos                                                                                                                                                           |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                  |
| Enlaces                 | RF16, [DD-002](DD-002-expediente.md), [DD-004](DD-004-territorio.md), [ADR-018](../adr/ADR-018-catalogo-espacial.md), [PR #34](https://github.com/CeNtAuRoOo/urban-pulse-app/pull/34), [OpenAPI](../api/backend/base-openapi.yaml) |

## 1. Resumen ejecutivo

Proponemos ampliar la gestión de incidencias para identificar el activo urbano afectado por un problema. El operador podrá seleccionarlo en el mapa o consultar sugerencias basadas en la ubicación y la categoría de la incidencia. Esta asociación será independiente de la agrupación de reportes ciudadanos en una incidencia normalizada, ya implementada en el backend. Reutilizaremos el catálogo espacial y tendremos en cuenta su traslado al microservicio de contexto urbano. El principal reto es conservar una referencia estable al activo, incluso si cambia o desaparece del catálogo.

## 2. Contexto y problema

La versión de referencia es `main`, commit [`f0079cc`](https://github.com/CeNtAuRoOo/urban-pulse-app/commit/f0079cc2822819b6ff6bba23f6741a498309c0a9), que incorpora la segunda fase de tramitación y el rediseño de reportes e incidencias mediante la PR #34.

### Modelo actual de reportes e incidencias

Un `Report` representa el aviso individual del ciudadano. Conserva su UUID, titular, título, descripción, ubicación, evidencias, fechas, versión y estado de revisión. Un `Incident` representa el expediente operativo del Ayuntamiento: tiene UUID, ubicación propia, categoría común, prioridad, departamento responsable, versión y estado de tramitación. Cada reporte pertenece a una única incidencia mediante `reports.incident_id`; una incidencia puede agrupar varios reportes. El alta crea ambos recursos en una misma transacción (`REPORTED` y `PENDING`, respectivamente).

El ciclo del reporte (`REPORTED`, `AWAITING_INFORMATION`, `VALIDATED`, `REJECTED`) es independiente del de la incidencia (`PENDING`, `ASSIGNED_TO_DEPARTMENT`, `WORK_ASSIGNED`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`). Las últimas fases operativas están definidas en el modelo, pero no todas están implementadas. Las fotografías permanecen asociadas al reporte, aunque este cambie de incidencia.

El módulo `duplicates` ya no registra parejas de incidencias en `duplicate_links`: esa tabla y el modelo `DuplicateLink` se han eliminado. Ahora sugiere incidencias candidatas para un reporte y permite al personal municipal cambiar su asociación. La confirmación es manual, conserva el reporte y sus evidencias y puede eliminar o archivar la incidencia provisional que queda sin miembros. La detección no crea por sí misma ninguna relación. La interfaz actual de duplicados todavía utiliza las rutas anteriores, por lo que habrá que adaptarla al nuevo contrato antes de incorporar la asociación de activos.

### Catálogo de activos urbanos

La API de contexto consulta `urban_context.features` en su propia base PostgreSQL/PostGIS. El catálogo utiliza identificadores numéricos locales, origen (`sourceTable`), categoría, descripción y geometrías EPSG:25830. `GET /api/v1/urban-assets` permite recorrer el catálogo por cursor o buscar las 500 coincidencias más próximas, con filtro de origen opcional en ambos casos. La búsqueda espacial recibe coordenadas WGS84 y un radio entre 1 y 5000 metros; devuelve geometrías WKT en EPSG:25830. Alembic instala el esquema y un proceso independiente publica los conjuntos seleccionados. El modelo futuro de OpenAPI contempla identificadores UUID y externos que no deben confundirse con los IDs numéricos actuales.

El problema que queda por resolver es distinto de los duplicados. Por ejemplo, varios ciudadanos pueden comunicar una avería en la misma farola y sus reportes terminar agrupados en una incidencia. El expediente podría asociarse además con la farola del inventario municipal. Esta última relación identifica el elemento físico, no otro reporte ni otra incidencia.

Documentos relacionados:

- [DD-002 — Expediente](DD-002-expediente.md): reglas vigentes de reasociación, concurrencia e historial.
- [DD-005 — Contexto urbano](DD-005-contexto-urbano.md): catálogo independiente, ingesta y contratos de consulta.
- [DD-007 — Dashboard municipal](DD-007-dashboard-municipal.md): mapa y ámbito operativo desde el que podrá seleccionarse un activo.
- [DD-008 — Evidencias](DD-008-almacenamiento-imagenes.md): conservación de la procedencia de las fotografías.
- [DD-009 — Auditoría](DD-009-auditoría.md): registro de reasociaciones y de cambios en las asociaciones con activos.

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Asociar una incidencia normalizada a un activo urbano existente.
- O2. Permitir que el operador seleccione el activo desde el mapa.
- O3. Sugerir activos próximos a partir de la ubicación operativa y la categoría de la incidencia.
- O4. Mantener independientes la agrupación de reportes y la asociación con activos.
- O5. Registrar quién confirma, modifica o retira la asociación y cuándo lo hace.
- O6. Conservar el comportamiento vigente de RF16 para la detección de duplicados.

**No objetivos**

- N1. Crear incidencias ficticias para representar activos.
- N2. Fusionar grupos con varios reportes o implementar su separación correctiva; ambas operaciones siguen pendientes (F05).
- N3. Modificar la fórmula, los umbrales o las precondiciones de la detección y reasociación actuales.
- N4. Rediseñar el catálogo espacial o implementar la ingesta y el despliegue de contexto urbano, tratados en DD-005.

El alcance incluye la asociación persistente, sus consultas, la selección en el mapa, la autorización, la trazabilidad y el tratamiento de fallos del catálogo. La selección de fuentes de datos abiertos y AEMET, el mantenimiento del inventario y la extracción de auditoría se abordan en sus respectivos diseños.

## 4. Requisitos y drivers arquitectónicos

| ID       | Tipo        | Necesidad / escenario                         | Criterio de aceptación y evidencia                                                           | Prioridad |
| -------- | ----------- | --------------------------------------------- | -------------------------------------------------------------------------------------------- | --------- |
| RF-016-A | Funcional   | Asociar una incidencia a un activo existente. | La asociación identifica ambos recursos sin alterar los reportes.                            | Alta      |
| RF-016-B | Funcional   | Seleccionar un activo desde el mapa.          | El operador confirma el activo seleccionado.                                                 | Alta      |
| RF-016-C | Funcional   | Sugerir activos próximos.                     | Los candidatos respetan los filtros espaciales y de categoría acordados.                     | Alta      |
| RF-016-D | Funcional   | Separar duplicados y activos.                 | Asociar un activo no cambia `reports.incident_id`, `associatedAt` ni `mergedInto`.           | Alta      |
| RF-016-E | Funcional   | Registrar la trazabilidad.                    | Se conserva el activo, incidencia, usuario, fecha y cambio realizado.                        | Alta      |
| RQ-016-A | Calidad     | Indisponibilidad temporal del catálogo.       | Las operaciones de incidencias y duplicados que no dependen del catálogo siguen funcionando. | Alta      |
| RQ-016-B | Calidad     | Evitar asociaciones ambiguas.                 | La interfaz muestra identidad, tipo, categoría y ubicación del activo.                       | Alta      |
| RC-016-A | Restricción | Conservar RF16.                               | Las pruebas vigentes de candidatos y reasociación siguen pasando.                            | Alta      |
| RC-016-B | Restricción | Respetar la identidad real del catálogo.      | No se confunde el ID numérico local con un UUID ni con un ID de proveedor.                   | Alta      |
| RC-016-C | Restricción | Paginación de consultas masivas.              | Los nuevos listados aplican paginación y límites documentados.                               | Alta      |

## 5. Arquitectura actual y dependencias

El [C4 vigente](../diagrams/README.md) sitúa `reports`, `incidents`, `duplicates` y `maps` dentro del backend modular y el catálogo en un servicio independiente. `DuplicateController` ofrece la consulta de candidatos y la confirmación; `DuplicateService` aplica las precondiciones y coordina las escrituras; `DuplicateCandidateRepository` calcula el ranking mediante SQL y PostGIS. El modelo de referencia se describe en [DD-002](DD-002-expediente.md).

La búsqueda de duplicados usa exclusivamente los datos de reportes e incidencias de la base principal. No depende del catálogo urbano ni de fuentes externas. El mapa proyecta un marcador por incidencia y excluye las absorbidas. La asociación con activos aún no está implementada; existe un diseño futuro en [OpenAPI de contexto urbano](../api/backend/paths/contexto-urbano.yaml).

El dominio conserva PostGIS para la detección de duplicados tras separar el catálogo.

## 6. Alternativas consideradas

| Alternativa | Descripción                                                                                    | Ventajas                                                     | Inconvenientes                                                                                        | Evidencia                                     |
| ----------- | ---------------------------------------------------------------------------------------------- | ------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------- | --------------------------------------------- |
| A           | Representar activos como incidencias y utilizar la agrupación de reportes para identificarlos. | Reutilización aparente del modelo.                           | Confunde inventario físico y problemas operativos; altera las reglas de reasociación y los recuentos. | Incompatible con DD-002.                      |
| B           | Crear una asociación independiente entre incidencia y activo.                                  | Mantiene los conceptos separados y facilita la trazabilidad. | Requiere persistencia, permisos y contrato de identidad del activo.                                   | OpenAPI ya contempla candidatos y asociación. |
| C           | Guardar solo las coordenadas del activo.                                                       | Menor dependencia del catálogo.                              | No permite identificar de forma inequívoca el elemento ni resolver sus cambios.                       | Varios activos pueden compartir ubicación.    |

Elegimos B. Una misma farola puede tener distintas averías en momentos diferentes; asociar varias incidencias con ella no implica que deban fusionarse. La identidad y el historial de cada expediente deben conservarse. La detección de duplicados seguirá utilizando sus propias reglas, sin emplear la coincidencia de activo como criterio automático.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

En el nivel de contexto no cambian los actores. El operador trabaja desde el mapa y el detalle del expediente. En el nivel de contenedores, el backend principal conserva la agrupación de reportes y será propietario de las asociaciones entre incidencias y activos; el servicio de DD-005 será propietario del catálogo. DD-009 recibirá los eventos de negocio de forma asíncrona. La flecha de validación desde el backend describe un consumidor REST futuro, aún sin implementar.

```mermaid
flowchart LR
    O[Operador municipal] --> F[Frontend Expo]
    F -->|REST| B[Backend principal]
    F -->|REST catálogo| C[Contexto urbano]
    B -.->|REST futuro con Bearer del usuario| C
    B --> P[(BD principal: reportes, incidencias y asociaciones)]
    C --> U[(BD contexto urbano)]
    B -->|Outbox y RabbitMQ| A[Auditoría]
    A --> D[(BD auditoría)]
```

La consulta de candidatos de activos toma las coordenadas y categoría del expediente desde el backend. El operador puede elegir uno de los candidatos o seleccionar otro activo del mapa. Al confirmar, el backend comprueba el permiso, la existencia del activo y las precondiciones del expediente, persiste la asociación y registra el acontecimiento de auditoría. La respuesta del cliente nunca se utiliza como prueba de existencia del activo ni de autorización.

### 7.2. Interfaces y contratos

**Duplicados: contrato implementado.** Las rutas se encuentran bajo `/api/v1/reports/{reportId}`:

| Operación                                      | Finalidad                                                                                       |
| ---------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `GET /reports/{reportId}/duplicate-candidates` | Hasta 20 incidencias candidatas únicas, ordenadas por puntuación descendente y UUID ascendente. |
| `PUT /reports/{reportId}/incident`             | Reasociar el reporte y devolver su detalle. La ETag se obtiene en el GET del reporte.             |

El candidato contiene `candidateIncidentId`, `score`, `distanceMeters`, `differenceHours`, `nonRejectedCount` y `reasons`. La confirmación exige `sourceIncidentId`, `incidentId`, `expectedReportVersion`, `expectedSourceIncidentVersion` y `expectedTargetIncidentVersion`. `categoryId` solo se admite y es obligatorio al incorporar el primer reporte validado a un destino pendiente sin categoría activa. Las antiguas rutas de duplicados bajo `/incidents` y el registro en `duplicate_links` no forman parte del contrato vigente.

**Activos: contrato propuesto.** Reutilizaremos el catálogo actual o su equivalente en DD-005. Para las operaciones ligadas al expediente, OpenAPI ya reserva estas rutas, marcadas como `future`:

| Operación                                       | Finalidad                                                         |
| ----------------------------------------------- | ----------------------------------------------------------------- |
| `GET /incidents/{incidentId}/asset-candidates`  | Consultar activos próximos, sin asociarlos automáticamente.       |
| `PUT /incidents/{incidentId}/asset-association` | Confirmar o reemplazar una asociación.                            |
| `GET /incidents/{incidentId}/urban-context`     | Consultar el contexto asociado, con procedencia y disponibilidad. |

Se propone añadir una operación de retirada de la asociación si se confirma el modelo de un único activo. El contrato futuro de `PUT` contempla una única asociación activa; la posibilidad de varios activos debe validarse con el cliente antes de ampliar ese contrato. Las rutas alternativas `urban-asset-candidates` y `urban-asset` del planteamiento inicial no son necesarias mientras podamos aprovechar las ya previstas.

Los candidatos incluirán el identificador, origen, nombre y categoría disponibles, geometría apta para el mapa, distancia y, cuando proceda, información sobre el método de selección. Se acordará la referencia estable con DD-005 antes de cerrar OpenAPI. Los nuevos listados masivos serán paginados; las sugerencias de duplicados conservan su top 20 acotado y el catálogo, los dos modos de [consulta vigentes](../api/README.md#activos-urbanos). Se mantendrá el formato de errores del proyecto.

### 7.3. Modelo y gestión de datos

```mermaid
erDiagram
    INCIDENT ||--o{ REPORT : agrupa
    REPORT ||--o{ ATTACHMENT : conserva
    INCIDENT ||--o{ ASSET_ASSOCIATION : vinculos_historicos
    URBAN_ASSET ||--o{ ASSET_ASSOCIATION : referencia_logica
```

`ASSET_ASSOCIATION` es una entidad propuesta, no una tabla existente. La cardinalidad histórica no determina cuántas asociaciones simultáneas se permitirán. `URBAN_ASSET` representa un recurso del catálogo externo; la relación del diagrama es lógica, no una FK entre bases de datos.

La asociación se almacenará en la base principal. Contendrá, como mínimo, su identificador, UUID de incidencia, referencia del activo, usuario, fecha, método (selección explícita o confirmación de sugerencia) y motivo opcional. Con el catálogo actual, la referencia puede utilizar el ID numérico y su origen. Al extraerlo, deberá acordarse una identidad estable que sobreviva a sucesivas ingestas; no se dará por hecho que el ID numérico se conserva al reconstruir la tabla. No se copiará el catálogo entero ni se duplicará la relación en cada reporte. Una instantánea descriptiva mínima del activo para consulta histórica queda por valorar.

Un traslado de reporte no mueve automáticamente una asociación del expediente de origen al destino. Si el origen tiene una asociación con un activo, proponemos considerar esa relación un hecho de negocio que obliga a conservarlo archivado, en vez de eliminarlo. La asociación sigue perteneciendo a su expediente histórico. Cualquier transferencia o sustitución del activo en el destino requerirá una decisión explícita. Esta regla se coordinará con `needsArchive()` y DD-009; no se consultará el microservicio de auditoría para decidir si se elimina el origen.

### 7.4. Criterios de detección y sugerencia

**Detección de duplicados vigente.** Se consideran dos observaciones del origen: la posición y fecha de creación del reporte y las de su incidencia actual. Para cada destino se consideran la observación operativa y las de sus reportes no rechazados. Se excluyen el origen, las incidencias absorbidas y las resueltas o cerradas. Una incidencia con todos sus reportes rechazados puede seguir siendo candidata por su observación operativa si cumple los demás criterios.

PostGIS realiza una preselección espacial a 251 metros mediante los índices GiST de geografía; se conserva únicamente cada pareja cuya distancia Haversine sea de hasta 250 metros, inclusive. La diferencia temporal no es un filtro de exclusión: a partir de 72 horas deja de aportar puntuación.

La puntuación de una pareja se calcula con:

- `d = 1 - distanciaMetros / 250`.
- `t = max(0, 1 - diferenciaHoras / 72)`.
- `r = min(numeroReportesNoRechazados / 10, 1)`.
- `c = 1` si ambas categorías conocidas coinciden; `0` si son distintas.

Con ambas categorías conocidas, `score = 0.54*d + 0.27*t + 0.09*c + 0.10*r`. Si falta alguna, `score = 0.60*d + 0.30*t + 0.10*r`. El respaldo satura a diez reportes. Cada incidencia aporta su mejor pareja (desempate por distancia, tiempo e identificador de observación); el ranking final devuelve hasta 20 destinos. Las razones `NEARBY_LOCATION`, `CLOSE_IN_TIME`, `SAME_CATEGORY` y `REPORT_SUPPORT` explican la pareja elegida. La puntuación es una heurística, no una probabilidad.

La confirmación puede elegir cualquier destino elegible aunque no aparezca en el ranking. El origen debe estar `PENDING`, sin archivar y contener un único reporte no rechazado. El destino debe ser distinto, no absorbido y no estar `RESOLVED` o `CLOSED`. La operación bloquea la cuenta, ambas incidencias en orden UUID, el reporte y, si corresponde, las categorías. Revalida el padre y las tres versiones, aplica la clasificación condicional y modifica la FK y `associatedAt` con el instante de negocio. El reporte conserva su UUID, titular, estado, contenido y evidencias; el destino conserva su ubicación y fecha de creación. El origen vacío se archiva mediante `mergedInto` si tiene historial operativo, referencias u otros hechos que deban conservarse; de lo contrario se elimina. La [regla vigente](DD-002-expediente.md#escrituras-y-precondiciones) se basa en historial operativo local. La orden registra el traslado en la Outbox sin consultar el registro de auditoría. No se implementa todavía la fusión de dos grupos multirreporte ni la separación correctiva.

**Sugerencias de activos.** Utilizarán la posición operativa de la incidencia, consultas espaciales del catálogo, el mapeo acordado de categorías y distancia al activo. Se mostrará información suficiente para distinguir activos cercanos y se permitirá seleccionarlos directamente en el mapa. No se trasladarán automáticamente las 72 horas ni los pesos de duplicados a elementos físicos estáticos. La selección explícita prevalece sobre la sugerencia; el radio y el mapeo se acordarán con el cliente.

### 7.5. Fallos, concurrencia y resiliencia

Si contexto urbano no está disponible, se mantendrá la creación, consulta y reasociación ordinaria de reportes e incidencias. Las sugerencias y la confirmación de activos fallarán de forma explícita cuando no se pueda validar su identidad; no se inventará una asociación ni se eliminará una existente. Se aplicarán tiempos de espera y reintentos acotados, sin mantener bloqueos de negocio durante una llamada remota. La verificación del activo y la escritura local no son una transacción distribuida; una retirada concurrente del catálogo se tratará mediante la política de referencias históricas acordada con DD-005.

En la escritura se revalidarán el permiso y la versión del expediente, se evitarán duplicidades y se respetará el orden de bloqueos del dominio. La asociación y su evento pendiente se guardarán juntos en la Outbox existente; no se bloqueará la gestión de incidencias por una caída de auditoría o RabbitMQ mientras pueda persistirse localmente el evento. La consulta de duplicados conserva su timeout JDBC de 5 segundos.

### 7.6. Seguridad

Las operaciones de asociación se reservan inicialmente a `OPERATOR` y `ADMIN`, de acuerdo con el contrato futuro; cualquier extensión departamental requiere definir su competencia. Se revalidará la cuenta activa, verificación de correo y autorización sobre el expediente, sin confiar en el rol mostrado por el frontend. Se comprobará la referencia de activo en el backend. Los marcadores públicos no conceden acceso a datos privados ni a la asociación operativa.

Se auditarán las altas, cambios y retiradas de asociaciones, con actor, instante, UUID de incidencia y referencias anterior/nueva cuando proceda. La reasociación de reportes ya genera `REPORT_REASSOCIATED` con los UUID de reporte, origen y destino, incluso si se elimina el origen. La [matriz de eventos](../events/producers.md) distingue este hecho de la futura asociación a activos. El [ADR-019](../adr/ADR-019-auditoria-integrada.md) recoge el transporte y los permisos de consulta. No se expondrán credenciales del catálogo ni de servicios externos al frontend.

### 7.7. Operación y despliegue

En la implementación actual, [`duplicate_candidates`](../observability.md#fases-internas) mide la búsqueda territorial de candidatos entre incidencias. El escenario `duplicates` contrasta el resultado esperado. La asociación con activos de contexto sigue siendo una propuesta independiente de esa medida.

La primera implementación podrá utilizar el catálogo local si DD-005 aún no está disponible; la arquitectura objetivo consume sus interfaces, sin acceder a tablas de otra base. Se medirán latencia de consultas espaciales, errores del catálogo y número de asociaciones. La procedencia, periodicidad y actualización de activos corresponden a DD-005. No se necesita un servicio adicional de duplicados ni una base propia para las asociaciones.

## 8. Decisiones y trade-offs

| Decisión                                                                        | Beneficio                                       | Coste / consecuencia                               | ¿Requiere ADR?                  |
| ------------------------------------------------------------------------------- | ----------------------------------------------- | -------------------------------------------------- | ------------------------------- |
| Separar la agrupación de reportes de la asociación de activos.                  | Modelo coherente y trazabilidad.                | Nueva relación y contrato.                         | Sí, al aprobar el modelo.       |
| Reutilizar el catálogo espacial mediante sus interfaces.                        | Evita duplicar datos y consultas.               | Dependencia de disponibilidad e identidad estable. | Coordinar con DD-005 y ADR-018. |
| Utilizar la identidad actual mientras exista el catálogo local.                 | Compatibilidad.                                 | Adaptación si cambia el identificador en DD-005.   | Si cambia la identidad, sí.     |
| Confirmación explícita por operador.                                            | Reduce asociaciones erróneas.                   | Interacción adicional.                             | No.                             |
| Conservar el origen con asociación histórica y no transferirla automáticamente. | Evita pérdida de contexto o cambios implícitos. | Revisión de reglas de archivo y pruebas.           | Revisar DD-002 y ADR-014.       |

## 9. Plan de implementación y migración

1. Validar con el cliente la cardinalidad, reglas de selección y correspondencia de categorías.
2. Acordar con DD-005 el identificador estable, consulta y tratamiento de activos retirados, y con DD-009 los eventos que se registrarán.
3. Adaptar el frontend al modelo `Report`/`Incident` y al nuevo contrato de duplicados; comprobar que la selección en el mapa distingue reportes, expedientes y activos.
4. Diseñar la relación persistente y concretar los contratos OpenAPI ya previstos, la autorización y las precondiciones de escritura.
5. Implementar consulta de candidatos, confirmación, retirada e historial; adaptar la regla de archivo a las nuevas referencias.
6. Integrar el registro de acontecimientos mediante el mecanismo vigente en cada etapa, con destino final en DD-009; añadir pruebas de concurrencia, seguridad y fallos del catálogo.
7. Actualizar diagramas, contratos y documentación.

No se migrará `duplicate_links`, que ya no existe en el esquema vigente. Se conservará el comportamiento de RF16. El cambio añade una funcionalidad independiente; la adaptación previa del cliente al contrato introducido en la PR #34 es una dependencia, no un resultado de este DD.

## 10. Estrategia de verificación y evaluación

| Requisito           | Prueba / experimento                                             | Entorno y datos                                                         | Criterio                                                                                                                                | Evidencia                          |
| ------------------- | ---------------------------------------------------------------- | ----------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------- |
| RF-016-A/B          | Seleccionar y asociar un activo.                                 | Catálogo de prueba y frontend.                                          | Identidades correctas; ningún reporte cambia de padre.                                                                                  | Prueba funcional e integración.    |
| RF-016-C            | Consultar candidatos próximos.                                   | PostgreSQL/PostGIS, geometrías y categorías de prueba.                  | Radio, orden y filtros correctos.                                                                                                       | Tests espaciales.                  |
| RF-016-D / RC-016-A | Asociar un activo y ejecutar detección de duplicados.            | `DuplicateScorerTest`, `DuplicatePostgresIT` y pruebas de reasociación. | Misma fórmula, top 20, límite inclusivo de 250 m, candidatos antiguos y reglas de reasociación; FK intacta por la asociación de activo. | Regresión.                         |
| RF-016-D            | Reasociar un reporte con evidencias y origen con/sin asociación. | Integración PostgreSQL.                                                 | Conservación de reporte y evidencias; archivo cuando corresponda; sin traslado automático del activo.                                   | Tests de dominio.                  |
| RF-016-E            | Confirmar, sustituir y retirar asociación; reasociar reporte.    | Integración con auditoría y datos sintéticos.                           | Actor, instante y referencias conservados; sin eventos válidos de operaciones revertidas.                                               | Tests y consultas de DD-009.       |
| RQ-016-A            | Detener catálogo o simular fallo.                                | Compose o doble del servicio.                                           | Operaciones ordinarias disponibles y fallo explícito al asociar.                                                                        | Prueba de resiliencia.             |
| RQ-016-B / RC-016-B | Activos próximos y actualización del catálogo.                   | Datos sintéticos con varios activos y revisiones.                       | Selección inequívoca y referencias históricas conservadas.                                                                              | Pruebas de contrato e integración. |
| RC-016-C            | Consultar listas extensas.                                       | Dataset representativo.                                                 | Paginación y límites del contrato.                                                                                                      | Tests API.                         |

Las pruebas locales permiten comprobar la lógica y los contratos. La estabilidad de los identificadores, las geometrías y la disponibilidad de las fuentes reales deberán evaluarse con la ingesta de DD-005. No se han ejecutado estas pruebas como parte de la revisión del diseño.

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo      | Descripción                                                               | Impacto | Acción                                                                       |
| --- | --------- | ------------------------------------------------------------------------- | ------- | ---------------------------------------------------------------------------- |
| H-1 | Hipótesis | Los activos tienen identidad estable y geometría utilizable.              | Alto    | Verificar con DD-005 y las fuentes.                                          |
| H-2 | Hipótesis | Las categorías pueden relacionarse con tipos de activo.                   | Medio   | Acordar el mapeo con el cliente.                                             |
| R-1 | Riesgo    | Varios activos próximos.                                                  | Alto    | Mostrar identidad y permitir selección explícita.                            |
| R-2 | Riesgo    | Activos retirados o modificados.                                          | Medio   | Conservar referencias históricas y definir su resolución.                    |
| R-3 | Riesgo    | La extracción del catálogo cambia los IDs.                                | Alto    | Acordar identidad estable antes de integrar.                                 |
| R-4 | Riesgo    | El frontend mantiene rutas antiguas de duplicados.                        | Alto    | Adaptarlo al contrato de reportes antes de entregar la funcionalidad.        |
| R-5 | Riesgo    | Carrera entre reasociación, asociación de activo y retirada del catálogo. | Alto    | Revalidar versiones, conservar el origen cuando corresponda y probar fallos. |
| Q-1 | Pregunta  | ¿Una o varias asociaciones activas por incidencia?                        | Alto    | Validar con el cliente; el contrato futuro actual contempla una.             |
| Q-2 | Pregunta  | ¿Qué radio y mapeo se utilizarán para candidatos de activos?              | Alto    | Acordar criterios y pruebas.                                                 |
| Q-3 | Pregunta  | ¿Qué información descriptiva se conservará al retirar un activo?          | Medio   | Resolver con DD-005 y DD-009.                                                |

## 12. Revisión y resultado

La propuesta mantiene la agrupación de reportes introducida en la PR #34 y añade una relación independiente con el activo físico. Quedan pendientes la validación del cliente, la identidad definitiva de los activos y las reglas de cardinalidad. ADR-018 describe el catálogo vigente; las decisiones nuevas se registrarán tras su aprobación.
