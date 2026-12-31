# DD-005 — Microservicio de contexto urbano con actualización periódica de datos

| Metadato                | Valor                                                                                                                                                                                                                         |
| ----------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Estado                  | Implementación en revisión. Validación formal pendiente                                                                                                                                                                                                                      |
| Autoría                 | Grupo 18 — Mario Fernández Calderón                                                                                                                                                                                           |
| Fecha / última revisión | 2026-11-30 / 2026-12-29                                                                                                                                                                                                                    |
| Iteración               | Iteración 1                                                                                                                                                                                                                   |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                          |
| Enlaces                 | [Issue #30](https://github.com/CeNtAuRoOo/urban-pulse-app/issues/30), [ADR-018](../adr/ADR-018-catalogo-espacial.md), [DD-004](DD-004-territorio.md), [DD-006](DD-006-duplicados.md), [DD-007](DD-007-dashboard-municipal.md) |

## 1. Resumen ejecutivo

El servicio Python separa consulta REST, ingesta municipal periódica y persistencia geoespacial del ciclo de incidencias. Expo consume el catálogo directamente. El dominio conserva la identidad y los permisos. AEMET se consulta por estación bajo demanda. La comparación de alternativas y sus límites se recoge en el apartado 6.

## 2. Contexto y problema

Antes de la extracción (ADR-018), el módulo `urban_context` estaba integrado en el backend principal. Utilizaba el catálogo espacial `cartografia.contexto_urbano` en PostgreSQL/PostGIS, con geometrías EPSG:25830 y un identificador numérico local. La instalación comenzaba vacía. La carga periódica de datos de Málaga todavía no formaba parte de ese modelo.

El catálogo tiene un ciclo de actualización distinto al de los reportes e incidencias. Incorporar la descarga y normalización al backend añadiría responsabilidades ajenas a la tramitación. La ampliación de la asignatura pide un microservicio independiente, con actualización periódica, base de datos propia e información meteorológica de AEMET. No disponemos todavía de una comparación de rendimiento que justifique la separación por motivos de latencia.

El nuevo catálogo servirá también de fuente para la [asociación de incidencias con activos](DD-006-duplicados.md) y, cuando se disponga de información territorial fiable, para los filtros del [dashboard municipal](DD-007-dashboard-municipal.md).

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Gestionar los datos de contexto urbano en un microservicio independiente del backend principal.
- O2. Actualizar los datos periódicamente y tolerar fallos de descarga y cambios de formato sin perder los últimos datos válidos.
- O3. Definir la comunicación entre el backend principal, el frontend y el nuevo microservicio.
- O4. Mantener el contexto urbano en una base de datos independiente, según el enunciado.
- O5. Incorporar la consulta de barrios y distritos de Málaga.

**No objetivos**

- N1. No se pretende sustituir el portal de Datos Abiertos del Ayuntamiento de Málaga. La selección concreta de conjuntos de datos y de observaciones meteorológicas de AEMET queda pendiente de validación.
- N2. No se rediseñará la interfaz del frontend en este cambio. La integración conserva la vista y el transporte HTTP compartido.
- N3. No se desarrollará una interfaz administrativa de edición del catálogo. La normalización será responsabilidad de la ingesta; las correcciones manuales de datos, si son necesarias, quedarán como tarea operativa controlada.

**Dentro del alcance:** creación del microservicio y de su base de datos, migraciones Alembic para la nueva base, descarga, normalización, actualización y nuevos contratos de comunicación. El dominio autoriza la lectura y el cliente consulta la API de contexto directamente.

**Fuera del alcance:** cambios en la lógica de tramitación, rediseño visual del frontend y edición administrativa del catálogo. Las fuentes habilitadas requieren revisión antes de su uso operativo.

## 4. Requisitos y drivers arquitectónicos

| ID    | Tipo           | Necesidad / escenario                                                                                             | Criterio de aceptación y evidencia                                                                         | Prioridad |
| ----- | -------------- | ----------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------- | --------- |
| RF-01 | Funcional      | Ejecutar contexto urbano como servicio independiente.                                                             | Arranque y conexión a su propia base en una prueba de integración.                                         | Alta      |
| RF-02 | Funcional      | Obtener, normalizar y almacenar datos municipales periódicamente y observaciones de AEMET a demanda.            | Descarga, transformación y ejecución periódica comprobadas mediante pruebas de integración.                | Alta      |
| RF-03 | Funcional      | Ofrecer REST reutilizable por el backend cuando haya un caso de uso.                                                                    | Probar el contrato publicado. Consumidor de incidencias pendiente de DD-006.                       | Media     |
| RF-04 | Funcional      | Gestionar geometrías y sistemas de referencia espacial.                                                           | Pruebas de almacenamiento de `Geometry` en PostGIS y transformación de EPSG:4326 a EPSG:25830.             | Media     |
| RF-05 | Funcional      | Permitir acceso directo con autorización vigente, separando la ingesta de la identidad. | Con identidad inaccesible, 503 en lecturas protegidas y publicación municipal independiente.       | Baja      |
| RQ-01 | Resiliencia    | Conservar los datos válidos ante fallos de descarga o cambios de formato.                                         | Simular datos con campos inesperados y errores de descarga; comprobar que no se pierde el catálogo válido. | Baja      |
| RQ-02 | Mantenibilidad | Documentar las interfaces REST pública e interna.                                                                            | Contratos accesibles y pruebas de integración que los utilizan.                                            | Media     |
| RQ-03 | Rendimiento    | Responder a las consultas dentro de tiempos adecuados para el uso previsto.                                       | Medir latencia y errores antes y después; acordar umbrales a partir de la línea base.                      | Media     |
| RC-01 | Restricción    | Mantener la compatibilidad con los datos geoespaciales municipales.                                               | Pruebas de almacenamiento y consulta de geometrías.                                                        | Alta      |
| RC-02 | Alcance        | No rediseñar la interfaz del frontend.                                                                            | Conservar las vistas y adaptar únicamente la integración cuando sea necesario.                             | Baja      |
| RC-03 | Restricción    | Reproducir el esquema y la normalización de los datos.                                                            | Reconstrucción de la base y pruebas de integración.                                                        | Alta      |

## 5. Arquitectura actual y dependencias

- **C4 Contexto/Contenedores:** [diagramas actuales](../diagrams/README.md).
- Expo consulta [catálogo y proximidad](../api/README.md#activos-urbanos) en contexto. Cada petición protegida requiere una decisión de identidad del dominio.
- El portal municipal, AEMET y PostgreSQL/PostGIS alimentan el servicio. El dominio mantiene PostGIS para [duplicados](DD-006-duplicados.md).

## 6. Alternativas consideradas

### Comunicación

| Alternativa               | Descripción                                                                         | Ventajas                                                                                     | Inconvenientes                                                                      | Criterio relacionado  |
| ------------------------- | ----------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------- | --------------------- |
| gRPC y REST               | gRPC para el backend; REST directo para las consultas del frontend.                 | Evita intermediarios en consultas independientes y ofrece contratos tipados entre servicios. | Dos interfaces que implementar, documentar, proteger y probar.                      | RF-03, RF-05 y RQ-03. |
| Solo gRPC                 | El backend consulta contexto urbano y atiende las peticiones del frontend.          | Un único protocolo interno; permite practicar gRPC.                                          | Menor experiencia del equipo; las consultas desde el frontend dependen del backend. | RF-05 y RQ-02.        |
| ConnectRPC con o sin REST | Utilizar ConnectRPC en lugar de gRPC, con posibilidad de acceso desde clientes web. | Contratos tipados y opciones de integración con el frontend.                                 | Menor familiaridad del equipo; compatibilidad por comprobar.                        | RQ-02.                |
| Solo REST                 | REST para clientes y servicios internos.                                            | Reutiliza conocimientos y herramientas existentes; menor complejidad.                        | No permite practicar gRPC; rendimiento comparativo aún sin medir.                   | RQ-03.                |

### Tecnologías de implementación

| Alternativa               | Descripción                                                             | Ventajas                                                                            | Inconvenientes                                                                                 | Criterio relacionado |
| ------------------------- | ----------------------------------------------------------------------- | ----------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------- | -------------------- |
| Python y C++              | Python para descarga, normalización e inserción; C++ para API y lógica. | Herramientas de procesamiento de datos y control de recursos en C++.                | Dos entornos; C++ añade complejidad a un servicio cuyo trabajo principal será consultar datos. | RF-02 y RQ-03.       |
| Python y Java/Spring Boot | Python para ingesta; Java para API y consultas.                         | Herramientas de procesamiento de datos en Python y reutilización del stack actual.  | Dos lenguajes y entornos; consumo de recursos de Spring Boot por medir.                        | RF-01 y RQ-02.       |
| Solo Python               | Ingesta y API en el mismo lenguaje.                                     | Menor diversidad tecnológica; bibliotecas de procesamiento geoespacial disponibles. | Rendimiento y adaptación de la API por comprobar.                                              | RQ-02 y RQ-03.       |

### Almacenamiento

| Alternativa                               | Descripción                                                    | Ventajas                                                                      | Inconvenientes                                                                                            | Criterio relacionado  |
| ----------------------------------------- | -------------------------------------------------------------- | ----------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- | --------------------- |
| PostgreSQL/PostGIS y JSONB                | Campos comunes en columnas; atributos variables en JSONB.      | Reutiliza las consultas espaciales y evita una tabla por cada tipo de activo. | Validación, consulta e indexación de los atributos variables más complejas.                               | RF-04, RC-01 y RQ-01. |
| PostgreSQL/PostGIS con tablas específicas | Una tabla común y tablas relacionadas según el tipo de activo. | Esquemas explícitos y soporte geoespacial.                                    | Más tablas y migraciones cuando cambian los atributos de origen; algunos campos tienen poca utilidad.     | RC-01 y RQ-01.        |
| MongoDB                                   | Colecciones de documentos con atributos variables.             | Flexibilidad ante cambios de formato.                                         | Habría que adaptar la normalización y comprobar la cobertura de las operaciones geoespaciales requeridas. | RF-04 y RQ-01.        |

**Criterios de comparación:** resiliencia de la ingesta, latencia, facilidad de mantenimiento y complejidad de integración.

Se elige solo REST y un subproyecto Python con dos procesos. La separación evita mantener un contrato RPC sin consumidor y permite reutilizar el cliente HTTP del frontend.

### Actualización periódica

| Alternativa | Ventaja | Coste o límite |
| --- | --- | --- |
| Cron o tarea externa | Puede invocar la ejecución puntual sin un proceso permanente | Necesita configuración, observabilidad y exclusión fuera de Compose |
| Temporizador en FastAPI | Menos procesos visibles | Se multiplica con cada worker y mezcla fallos de descarga con el ciclo de la API |
| Ofelia sobre Docker | Planificación declarativa de comandos | Añade un contenedor con acceso al socket y requiere que la imagen destino incluya el ejecutable |
| Proceso independiente de la misma imagen | Un paquete, parada independiente y calendario persistente por conjunto | Hay que supervisar la unidad y las reservas caducadas |

La primera propuesta de la PR combinaba Python, Spring Boot y dos protocolos. La [decisión revisada](../adr/ADR-020-contexto-urbano-microservicio.md) conserva la separación de procesos y descarta la duplicidad de interfaces. Entre la base municipal compartida, otra base lógica y una instancia propia se elige esta última en Compose. Aísla permisos y restauración a cambio de una base adicional que mantener. En destino cabe otra base independiente si se verifican aislamiento y presupuesto de conexiones. Se conservan columnas comunes explícitas. JSONB sirve de transporte temporal para el lote, sin replicar propiedades crudas del proveedor.

## 7. Diseño implementado

### 7.1. Responsabilidades

En [C4](../diagrams/c4-containers.mmd), Expo llama a FastAPI con el Bearer original. Contexto pide autorización al dominio, único propietario de la identidad. El [canal interno](../api/internal/openapi.yaml) verifica la clave exclusiva del servicio, la cuenta activa, firma, expiración, versión, rol CITIZEN y verificación de correo. El único dato de éxito es el sujeto para el cursor. Sin decisión segura devuelve 503. Esta dependencia añade una llamada por petición y limita RF-05. Las sondas y la ingesta siguen disponibles sin el dominio. La tramitación de reportes funciona aunque falten fuentes de contexto.

### 7.2. Contrato de lectura

El [OpenAPI de contexto](../api/urban-context-service/openapi.json) se obtiene de FastAPI. Todas las rutas de negocio son GET bajo `/api/v1`.

| Recurso | Lectura |
| --- | --- |
| `/datasets`, `/datasets/{datasetId}` | Versiones publicadas, proveedor, licencia, tipo, recuento y fechas de publicación y comprobación |
| `/urban-assets`, `/urban-assets/{assetId}` | Catálogo y detalle vigentes. Filtros de origen y categoría, proximidad con radio de 1 a 5.000 m, máximo 500 coincidencias y `hasMore` |
| `/neighborhoods`, `/districts`, `/areas/lookup` | Áreas del catálogo y resolución por posición. `ST_Covers` incluye límites, menor superficie y después menor ID en solapamientos |
| `/weather/stations`, `/weather/observations` | Estaciones autorizadas, histórico global o por estación, última lectura con `pageSize=1` y estado de frescura |

Las colecciones usan continuaciones protegidas y deterministas, sin instantánea entre consultas. Las respuestas no incluyen propiedades libres. La identidad pública de un activo es un número local estable durante las actualizaciones de ese catálogo. [Garantías del catálogo](DD-004-territorio.md#catálogo-espacial) · [Filtros y errores](../api/README.md#contexto-urbano).

### 7.3. Datos y actualización

El [modelo relacional](../diagrams/relacional-04-contexto.mmd) mantiene un único catálogo. Cada conjunto fija proveedor y tipo. La combinación de conjunto, recurso e identificador externo impide colisiones. Si falta este último, la huella de geometría, nombre y categoría evita usar la posición de la fila. Un cambio de representación sin ID puede implicar retirada y alta. Por eso una asociación histórica necesitará conservar tanto la referencia como la versión observada.

El proceso municipal comprueba los turnos persistidos desde el arranque. Por defecto transcurre un día entre publicaciones y quince minutos antes de volver a intentar una fallida. [La ingesta](../diagrams/contexto-ingesta.mmd) usa un manifiesto de recursos de Málaga. Comprueba todos los recursos, CRS y límites, transforma a EPSG:25830 y publica o revierte la versión completa. Se registra cada intento y solo se retiran ausentes en una publicación completa. No se almacena el contenido bruto. La [guía del servicio](../../urban-context-service/README.md#publicación-municipal) detalla las fuentes admitidas, la identidad y los límites.

[AEMET](../diagrams/contexto-aemet.mmd) se consulta bajo demanda para una estación conocida. La primera página sin fechas reutiliza una sincronización de menos de 30 minutos por defecto. Históricos, consultas globales y páginas siguientes son locales. La concesión temporal evita descargas simultáneas. Se deduplica por estación e instante y se actualiza la sincronización incluso con una serie válida vacía. El plazo total, reintentos con espera aleatoria y circuito por estación limitan el coste de los fallos. La respuesta identifica antigüedad y uso del histórico. Sin datos previos durante un fallo se devuelve 503.

## 8. Decisiones y consecuencias

La [Issue #30](https://github.com/CeNtAuRoOo/urban-pulse-app/issues/30) plantea evaluar el cambio. Los apartados 2 y 5 identifican la dependencia original y la actual. El apartado 6 compara REST con gRPC y ConnectRPC, cuatro formas de programación y alternativas de almacenamiento y ejecución. El apartado 7 concreta los cambios. La separación permite actualizar sin desplegar el dominio y requiere administrar otra base, permisos y supervisión. No se ha medido una mejora de latencia ni se da por aprobada la revisión.

## 9. Migración y reversión

La extracción retira las operaciones públicas de activos del contrato municipal y las sirve en un origen propio. La nueva interfaz interna es aditiva respecto a la de auditoría. La [transición](../../urban-context-service/README.md#transición-del-catálogo) se realiza antes del primer despliegue y no requiere trasladar datos reales. Se elimina el catálogo de la V1 municipal y cambia su checksum. El dominio se instala en una base vacía y Alembic crea el catálogo en otra. Los volúmenes del prototipo quedan fuera de este arranque.

## 10. Verificación y evaluación

| Requisitos | Evidencia y límites |
| --- | --- |
| RF-01, RC-03 | Construcción del paquete, Compose, Alembic desde cero, comprobación de revisión y sondas locales |
| RF-02, RF-04, RC-01 | Recursos sintéticos, PostgreSQL/PostGIS real, cambio de CRS, límites, solapamientos, orden, idempotencia y retiradas |
| RF-03, RF-05, RQ-02 | Contrato generado, permisos en Spring, llamadas desde Expo y errores de delegación. La asociación con incidencias sigue en diseño |
| RQ-01 | Fallos de descarga y publicación, reserva, caducidad, reintentos, concurrencia, caché y recuperación |
| RC-02 | Pruebas del cliente de activos, paginación, proximidad, detalle y recuperación de error |
| RQ-03 | Pendiente medir el catálogo en destinos comparables. Los escenarios k6 del dominio y auditoría no miden contexto |

Para comparar latencia habría que fijar hardware, conjuntos y geometrías, distribución de radios, concurrencia, estado de caché, red e identidad. Distinguir aciertos, refrescos y fallos, medir p50, p95, p99, peticiones por segundo y errores tras calentamiento, y repetir con las mismas cargas. [Pruebas reproducibles](../testing.md#contexto-urbano).

La [observación de contexto](../observability.md#contexto-y-publicación) distingue el tiempo de autorización del de consulta y el refresco meteorológico de la lectura de histórico. La API y el programador mantienen registros de proceso independientes. El último turno, su duración y las marcas de comprobación y publicación se obtienen de PostgreSQL, también para `once`. Los ensayos de actualización, circuito y recuperación utilizan respuestas sintéticas. La [verificación integrada](../testing.md#observabilidad-y-rendimiento) no evalúa la capacidad de los proveedores reales.

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo      | Descripción                                                                               | Impacto                                                       | Acción                                                   |
| --- | --------- | ----------------------------------------------------------------------------------------- | ------------------------------------------------------------- | -------------------------------------------------------- |
| H-1 | Hipótesis | El portal municipal y AEMET seguirán ofreciendo los conjuntos de datos seleccionados.     | Posible pérdida de información si desaparecen.                | Supervisar su disponibilidad.                            |
| H-2 | Hipótesis | Los identificadores de los datos municipales serán suficientemente estables.              | Posibles duplicados o asociaciones incorrectas.               | Validar los identificadores durante la ingesta.          |
| R-1 | Riesgo    | Cambios inesperados en los formatos de los datos.                                         | Fallos de normalización.                                      | Implementar validaciones y tratamiento de errores.       |
| R-2 | Riesgo    | Indisponibilidad de una fuente externa.                                                   | Datos desactualizados.                                        | Conservar la última versión válida y generar alertas.    |
| R-3 | Riesgo    | Reutilizar una base de desarrollo con el historial Flyway anterior. | El checksum de V1 impide arrancar el dominio. | Usar el proyecto de integración nuevo y comprobar las migraciones en bases vacías. |
| R-4 | Riesgo | Deriva de permisos o caída de identidad | Lecturas temporalmente indisponibles | Denegar y comprobar la clave y la disponibilidad del dominio |
| R-5 | Riesgo | Competencia por conexiones o refrescos | Saturación del pool | Límites y concesiones sin transacción HTTP abierta |
| R-6 | Riesgo | Geometrías complejas y consultas lentas | Latencia alta | Revisar índices, planes y tamaños con datos representativos |
| Q-1 | Operación | Aislamiento y restauración en destino | Capacidad y coste | Verificar extensión, TLS, roles, copias y presupuesto de conexiones |
| Q-4 | Producto | ¿Qué disponibilidad y latencia se exigen? | Objetivos sin acordar | Acordar umbrales tras una línea base |
| Q-5 | Datos | ¿Qué inventarios y estaciones usar en producción? | Cobertura y licencia | Validar con el cliente el manifiesto y la política de retirada |

La implementación resuelve Q-2 y Q-8 mediante una imagen y dos procesos, Alembic y publicación transaccional. Q-3 se configura por entorno. Q-6 se resuelve en el canal de identidad. Q-7 requiere aún la decisión sobre identidad histórica de las asociaciones de DD-006.

## 12. Revisión y resultado

Implementación lista para contrastar con los criterios de diseño. Pendientes la validación del equipo y del cliente, las fuentes y licencias en destino y las mediciones de rendimiento. La aprobación formal no se deduce de la existencia del código.
