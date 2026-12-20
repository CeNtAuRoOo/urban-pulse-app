# DD-005 — Microservicio de contexto urbano con actualización periódica de datos

| Metadato                | Valor                                                                                                                                                                                                                         |
| ----------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Estado                  | Borrador                                                                                                                                                                                                                      |
| Autoría                 | Grupo 18 — Mario Fernández Calderón                                                                                                                                                                                           |
| Fecha / última revisión | 2026-11-30                                                                                                                                                                                                                    |
| Iteración               | Iteración 1                                                                                                                                                                                                                   |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                          |
| Enlaces                 | [Issue #30](https://github.com/CeNtAuRoOo/urban-pulse-app/issues/30), [ADR-018](../adr/ADR-018-catalogo-espacial.md), [DD-004](DD-004-territorio.md), [DD-006](DD-006-duplicados.md), [DD-007](DD-007-dashboard-municipal.md) |

## 1. Resumen ejecutivo

Proponemos separar el contexto urbano del backend principal y dotarlo de una base de datos propia. Un proceso en Python descargará y normalizará periódicamente los datos externos; una API Java con Spring Boot ofrecerá consultas REST al frontend y gRPC al backend. Se utilizará PostgreSQL con PostGIS y JSONB para gestionar las geometrías y los atributos variables. El servicio conservará la última versión válida de cada conjunto de datos ante fallos de descarga o normalización. La selección definitiva de fuentes, la incorporación de AEMET y las frecuencias de ingesta deberán concretarse con el cliente.

## 2. Contexto y problema

El módulo `urban_context` está integrado en el backend principal. Utiliza el catálogo espacial `cartografia.contexto_urbano` en PostgreSQL/PostGIS, con geometrías EPSG:25830 y un identificador numérico local. Se han preparado datos del portal de Datos Abiertos del Ayuntamiento de Málaga, pero no existe una ingesta periódica acreditada y el catálogo que instala el esquema comienza vacío. El modelo vigente ya unifica las consultas en un catálogo; no se presupone que todas las tablas del modelo conceptual estén implementadas.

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
- N2. No se rediseñará la interfaz del frontend en este cambio. La adaptación de su cliente HTTP para consumir directamente la nueva API será una tarea de integración.
- N3. No se desarrollará una interfaz administrativa de edición del catálogo. La normalización será responsabilidad de la ingesta; las correcciones manuales de datos, si son necesarias, quedarán como tarea operativa controlada.

**Dentro del alcance:** creación del microservicio y de su base de datos, adaptación de las migraciones Flyway, descarga, normalización, actualización y nuevos contratos de comunicación. Se incluye la adaptación del acceso al catálogo en el backend y la integración del cliente con la API directa.

**Fuera del alcance:** cambios en la lógica de tramitación, rediseño visual del frontend y edición administrativa del catálogo. La selección detallada de fuentes e intervalos de actualización se concretará antes de desarrollar la ingesta.

## 4. Requisitos y drivers arquitectónicos

| ID    | Tipo           | Necesidad / escenario                                                                                             | Criterio de aceptación y evidencia                                                                         | Prioridad |
| ----- | -------------- | ----------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------- | --------- |
| RF-01 | Funcional      | Ejecutar contexto urbano como servicio independiente.                                                             | Arranque y conexión a su propia base en una prueba de integración.                                         | Alta      |
| RF-02 | Funcional      | Obtener, normalizar y almacenar periódicamente los datos de las fuentes seleccionadas, incluido AEMET.            | Descarga, transformación y ejecución periódica comprobadas mediante pruebas de integración.                | Alta      |
| RF-03 | Funcional      | Permitir consultas desde el backend principal.                                                                    | Una prueba de integración comprueba las consultas a través del contrato documentado.                       | Media     |
| RF-04 | Funcional      | Gestionar geometrías y sistemas de referencia espacial.                                                           | Pruebas de almacenamiento de `Geometry` en PostGIS y transformación de EPSG:4326 a EPSG:25830.             | Media     |
| RF-05 | Funcional      | Permitir consultas directas aun cuando el backend esté detenido, si es posible autenticar y autorizar al usuario. | Consultas correctas al servicio con el backend detenido y los recursos de autenticación disponibles.       | Baja      |
| RQ-01 | Resiliencia    | Conservar los datos válidos ante fallos de descarga o cambios de formato.                                         | Simular datos con campos inesperados y errores de descarga; comprobar que no se pierde el catálogo válido. | Baja      |
| RQ-02 | Mantenibilidad | Documentar las interfaces REST y gRPC.                                                                            | Contratos accesibles y pruebas de integración que los utilizan.                                            | Media     |
| RQ-03 | Rendimiento    | Responder a las consultas dentro de tiempos adecuados para el uso previsto.                                       | Medir latencia y errores antes y después; acordar umbrales a partir de la línea base.                      | Media     |
| RC-01 | Restricción    | Mantener la compatibilidad con los datos geoespaciales municipales.                                               | Pruebas de almacenamiento y consulta de geometrías.                                                        | Alta      |
| RC-02 | Alcance        | No rediseñar la interfaz del frontend.                                                                            | Conservar las vistas y adaptar únicamente la integración cuando sea necesario.                             | Baja      |
| RC-03 | Restricción    | Reproducir el esquema y la normalización de los datos.                                                            | Reconstrucción de la base y pruebas de integración.                                                        | Alta      |

## 5. Arquitectura actual y dependencias

- **C4 Contexto/Contenedores:** [diagramas actuales](../diagrams/README.md).
- **Flujo actual:** el backend consulta el catálogo PostgreSQL/PostGIS y devuelve por REST el [catálogo por cursor o los resultados por proximidad](../api/README.md#activos-urbanos). Las descargas y transformaciones previas no constituyen una ingesta periódica implementada.
- **Dependencias:** portal municipal de Datos Abiertos, AEMET (pendiente de integración), PostgreSQL/PostGIS y consumidores del catálogo. El backend seguirá necesitando PostGIS para la detección de duplicados aunque se extraiga el catálogo ([DD-006](DD-006-duplicados.md)).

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

Proponemos una API Java/Spring Boot y un proceso de ingesta Python, con PostgreSQL/PostGIS y JSONB para atributos variables. REST atenderá las consultas directas del frontend; gRPC se utilizará para la comunicación interna con el backend. La combinación permite practicar ambos protocolos, pero exige mantener dos contratos. Mediremos el rendimiento antes de atribuirle una ventaja frente a REST. La base de datos será independiente; su ubicación física queda por concretar.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

En el nivel de contexto (L1) se mantienen los actores y se incorpora AEMET como fuente externa, además del portal municipal. En el nivel de contenedores (L2) se añade el microservicio de contexto urbano y su base de datos; véase el [diagrama de la propuesta inicial](https://github.com/CeNtAuRoOo/urban-pulse-app/blob/documentacion-design-document-contexto-urbano/docs/diagrams/images/DD-005-propuesta-c4-containers.svg), que habrá que actualizar con las fuentes acordadas. El diseño distingue tres responsabilidades:

- **API de contexto urbano:** Spring Boot, REST y gRPC, gestión de peticiones y reglas de acceso.
- **Persistencia:** PostgreSQL/PostGIS, consultas geoespaciales y atributos variables en JSONB.
- **Ingesta:** proceso Python para descargar, validar, transformar y almacenar los datos.

```mermaid
flowchart LR
    M[Datos Abiertos de Málaga] --> I[Ingesta Python]
    W[AEMET] --> I
    I --> D[(PostgreSQL/PostGIS)]
    F[Frontend Expo] -->|REST| A[API contexto urbano]
    B[Backend principal] -->|gRPC| A
    A --> D
```

La ingesta obtendrá periódicamente los conjuntos de datos seleccionados, validará y normalizará los resultados, y publicará los datos válidos en la base. Registrará el resultado de cada ejecución, incluidos los errores y conjuntos que no se hayan podido procesar. Las consultas de los consumidores no ejecutarán la descarga: se resolverán sobre los últimos datos válidos almacenados.

### 7.2. Interfaces y contratos

Las interfaces deberán ofrecer operaciones orientadas a las necesidades de los consumidores, sin exponer directamente el esquema interno de la base de datos.

#### 7.2.1. API REST propuesta

| Método | Ruta                                         | Descripción                                   |
| ------ | -------------------------------------------- | --------------------------------------------- |
| GET    | `/api/v1/urban-context/datasets`             | Listar conjuntos de datos.                    |
| GET    | `/api/v1/urban-context/datasets/{datasetId}` | Consultar un conjunto de datos.               |
| GET    | `/api/v1/urban-context/features`             | Consultar elementos urbanos con filtros.      |
| GET    | `/api/v1/urban-context/features/{featureId}` | Consultar un elemento por identificador.      |
| GET    | `/api/v1/urban-context/neighborhoods`        | Consultar barrios.                            |
| GET    | `/api/v1/urban-context/districts`            | Consultar distritos.                          |
| GET    | `/api/v1/urban-context/areas/lookup`         | Obtener el barrio o distrito de una posición. |
| GET    | `/actuator/health`                           | Comprobar la salud del servicio.              |

Las rutas son propuestas. Las colecciones de lectura masiva utilizarán paginación y límites documentados. Los filtros geográficos podrán incluir conjunto de datos, tipo, área o proximidad a una coordenada. Se acordará la representación y consulta de observaciones meteorológicas al seleccionar los datos de AEMET. Para las asociaciones de DD-006, la API deberá permitir resolver la identidad de un activo y distinguir su retirada de una indisponibilidad temporal.

#### 7.2.2. API gRPC propuesta

Se propone definir un servicio gRPC con operaciones equivalentes a las consultas internas más habituales. Como mínimo, se deberán evaluar:

- `GetFeature`: obtener un elemento por identificador.
- `SearchFeatures`: buscar elementos aplicando filtros.
- `ListDatasets`: listar los conjuntos de datos disponibles.
- `LookupAdministrativeArea`: identificar el barrio o distrito
  asociado a una posición, si la información está disponible.

Los nombres son orientativos. Los mensajes Protocol Buffers deberán definir tipos, campos opcionales, paginación, límites y códigos de error.

### 7.3. Modelo y gestión de datos

La base de datos del microservicio será independiente de la base de datos del servicio de incidencias.

La opción propuesta es PostgreSQL con PostGIS. El uso de JSONB se limitará a atributos variables o específicos de los conjuntos de datos, manteniendo en columnas relacionales aquellos campos que requieran integridad, indexación o consulta frecuente.

El microservicio de contexto urbano será el único propietario de los datos urbanos normalizados. Los demás servicios accederán a ellos mediante las interfaces definidas.

La normalización deberá definir cómo se identifica un elemento de forma estable. Cuando la fuente proporcione un identificador fiable, se conservará como identificador de origen. La referencia que utilicen las asociaciones de DD-006 deberá ser estable entre ingestas; los identificadores locales actuales no garantizan por sí solos esa estabilidad. Los barrios y distritos empleados por DD-007 deberán poder consultarse con su procedencia y vigencia. Se conservará también la procedencia y fecha de las observaciones meteorológicas.

### 7.4. Fallos, concurrencia y resiliencia

El servicio mantendrá la última versión válida de los datos aunque falle una ejecución de ingesta.

Ante un fallo de conexión, timeout, respuesta HTTP no satisfactoria o fichero incompleto:

- La ejecución se marcará como fallida.
- Se registrará el motivo del error.
- Se aplicarán reintentos limitados con espera incremental para
  errores transitorios.
- No se sustituirán los datos válidos existentes por datos
  incompletos.
- Se generará una alerta si se supera el umbral de fallos o de
  antigüedad de los datos.

El proceso de normalización deberá validar la estructura recibida. Si aparecen campos nuevos, se deberá decidir si pueden conservarse como atributos adicionales o si requieren adaptar el modelo.

Si desaparecen campos obligatorios, cambian tipos incompatibles o las geometrías no pueden interpretarse, el conjunto afectado deberá rechazarse o ponerse en cuarentena. El comportamiento exacto dependerá de la criticidad del campo. En ningún caso se permitirá que una actualización parcialmente válida sobrescriba el conjunto de datos vigente.

### 7.5. Seguridad

La seguridad seguirá las políticas de identidad de UrbanPulse. El mecanismo concreto de validación de JWT y permisos sigue pendiente: los tokens actuales no contienen roles y la verificación consulta la base principal. Deberá acordarse una solución compatible con RF-05; no basta con validar la firma. El acceso SQL restringido propuesto para auditoría en DD-009 es específico de ese servicio y no se adopta automáticamente aquí.

Las interfaces no deberán quedar expuestas sin protección. Se integrarán con el mecanismo de autenticación y autorización utilizado por el resto de la plataforma.

Se deberán definir los permisos necesarios para:

- Consultar el catálogo de conjuntos de datos.
- Consultar elementos urbanos.
- Acceder a información administrativa o geográfica.
- Ejecutar o supervisar procesos de ingesta, si se expone alguna
  operación operativa.

Los consumidores internos, como el servicio de incidencias, deberán autenticarse mediante el mecanismo de comunicación entre servicios definido por la plataforma.

Las credenciales de base de datos, tokens y otros secretos se gestionarán mediante el mecanismo seguro de configuración de la infraestructura. No se almacenarán en el repositorio ni se incluirán en imágenes de contenedor.

Se separará la configuración por entorno y se evitará incluir valores sensibles en logs.

### 7.6. Operación y despliegue

El microservicio se desplegará de forma independiente del servicio de incidencias. Se recomienda empaquetar la API y el proceso de ingesta en unidades desplegables diferenciadas cuando sus necesidades de escalado, ejecución o disponibilidad sean distintas.

La base de datos PostGIS será un recurso persistente propio del servicio. Su ubicación y operación deberán seguir los estándares de infraestructura de UrbanPulse.

Se deberán exponer comprobaciones diferenciadas:

- **Liveness:** indica si el proceso está vivo y puede continuar
  ejecutándose.
- **Readiness:** indica si el servicio está preparado para recibir
  peticiones.
- **Estado de ingesta:** indica la fecha y resultado de la última
  ejecución por conjunto de datos.

La indisponibilidad temporal de una fuente no impedirá atender consultas si existe una versión válida de los datos y la base está operativa.

## 8. Decisiones y trade-offs

| Decisión propuesta                                | Beneficio                                                        | Coste / consecuencia                                                                    | ¿Requiere ADR?                              |
| ------------------------------------------------- | ---------------------------------------------------------------- | --------------------------------------------------------------------------------------- | ------------------------------------------- |
| Extraer contexto urbano del backend.              | Ciclo de vida y responsabilidades separados.                     | Nuevo servicio, adaptación de consumidores y operación adicional.                       | Sí.                                         |
| Base de datos propia.                             | Propiedad e independencia del modelo.                            | Conexiones, migraciones y copias de seguridad propias.                                  | Sí.                                         |
| PostgreSQL/PostGIS y JSONB.                       | Consultas espaciales, campos comunes y atributos flexibles.      | Gestión de CRS, geometrías, validación e índices.                                       | Revisar ADR-018; registrar el nuevo modelo. |
| Python para ingesta y Java para consultas.        | Cada componente utiliza las herramientas adecuadas a su trabajo. | Dos entornos; hay que definir la frontera de escritura.                                 | Sí.                                         |
| REST y gRPC.                                      | Acceso directo del frontend y contratos tipados entre servicios. | Dos interfaces; habrá que comprobar que ambos consumidores las necesitan.               | Sí.                                         |
| Conservar la última versión válida.               | Los fallos de ingesta no dejan vacío el catálogo.                | Carga temporal, validación y publicación controlada; almacenamiento temporal adicional. | Si condiciona el mecanismo de versionado.   |
| Planificador con periodicidad por fuente.         | Actualización adaptada a cada conjunto de datos.                 | Control de concurrencia, reintentos, alertas y configuración.                           | No necesariamente.                          |
| Migraciones versionadas.                          | Reconstrucción reproducible de la base.                          | Coordinación con las versiones del servicio.                                            | Referenciar la política de migraciones.     |
| Acceso al catálogo únicamente por sus interfaces. | Independencia del esquema interno.                               | Diseñar, versionar y mantener los contratos de los consumidores.                        | Sí, junto con la extracción.                |
| Métricas, logs, salud y alertas de ingesta.       | Detección de fallos y datos desactualizados.                     | Instrumentación, umbrales y procedimientos de respuesta.                                | No necesariamente.                          |

La extracción del contexto urbano es una exigencia de la asignatura. La API y la ingesta podrán evolucionar por separado; se revisará si necesitan unidades de despliegue distintas. También se confirmará que existen consumidores reales para REST y gRPC antes de cerrar ambos contratos. Si una sola interfaz cubre las necesidades sin un perjuicio relevante, podremos simplificar esta parte sin alterar la separación del servicio.

Antes de implementar debemos concretar el aislamiento de la base de datos, la coordinación entre Python y Java, el componente responsable de escribir, la publicación segura de nuevas versiones, los consumidores de ambas interfaces y la herramienta de migraciones. La selección de conjuntos municipales y observaciones de AEMET, su periodicidad y antigüedad máxima, el mecanismo de autenticación y la identidad estable de los activos se acordarán con el cliente y los responsables de DD-006 y DD-007.

Los ADR se numerarán al registrarlos, sin reutilizar los identificadores ADR-001 a ADR-018 que ya existen. Las decisiones principales que requieren registro son la extracción, persistencia independiente, reparto Python/Java, comunicación REST/gRPC y publicación de versiones válidas.

## 9. Plan de implementación y migración

La implementación se realizará de forma incremental para reducir riesgos y evitar interrupciones en el servicio de incidencias.

1. **Preparación:** crear la nueva base de datos PostgreSQL/PostGIS y configurar las migraciones.
2. **Ingesta:** implementar en Python la descarga, normalización, validación y almacenamiento periódico de los datos.
3. **Microservicio:** desarrollar la API Java con Spring Boot, incluyendo las interfaces REST y gRPC.
4. **Integración:** adaptar el servicio de incidencias para consultar los datos mediante gRPC y habilitar el acceso REST correspondiente.
5. **Migración:** trasladar los datos disponibles si procede, o reconstruir el catálogo a partir de las fuentes, comprobando identificadores, atributos y geometrías.
6. **Despliegue:** desplegar el nuevo servicio, verificar su funcionamiento y retirar progresivamente las tablas antiguas.

**Pruebas y transición:** se comprobará que las consultas del nuevo servicio ofrecen resultados equivalentes a los anteriores y que el frontend mantiene su funcionamiento tras adaptar el cliente HTTP.

**Plan de reversión:** si aparecen errores durante la migración, se podrá recuperar temporalmente la configuración anterior, manteniendo las tablas antiguas hasta confirmar la estabilidad del nuevo servicio.

**Dependencias:** portal de Datos Abiertos del Ayuntamiento de Málaga, AEMET, infraestructura de despliegue y adaptación del backend y el cliente HTTP.

**Impacto en versiones anteriores:** será necesario adaptar el servicio de incidencias para utilizar el nuevo microservicio, y adaptar el cliente HTTP cuando consuma directamente la API de contexto urbano, sin rediseñar sus vistas.

---

## 10. Estrategia de verificación y evaluación

Se realizarán pruebas funcionales, de integración, geoespaciales, de resiliencia y de rendimiento para comprobar el cumplimiento de los requisitos.

| Requisito     | Prueba / experimento                                                                         | Métrica / evidencia esperada                                                                         |
| ------------- | -------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| RF-01         | Desplegar el microservicio independientemente.                                               | Arranque correcto y conexión con su propia base de datos.                                            |
| RF-02         | Descargar y normalizar datos municipales y meteorológicos seleccionados; repetir la ingesta. | Datos almacenados correctamente, actualización periódica y pruebas de transformación satisfactorias. |
| RF-03         | Consultar desde incidencias mediante gRPC.                                                   | Respuestas correctas y pruebas de integración satisfactorias.                                        |
| RF-04 / RC-01 | Realizar pruebas de almacenamiento y consultas geoespaciales.                                | Geometrías y sistemas de referencia correctamente interpretados.                                     |
| RF-05         | Consultar mediante REST con el backend detenido y los recursos de autenticación disponibles. | Las consultas autorizadas siguen funcionando.                                                        |
| RQ-01         | Simular fallos de descarga y cambios inesperados en los datos.                               | Se conservan los últimos datos válidos y los errores quedan registrados.                             |
| RQ-02         | Revisar y probar la documentación de las interfaces.                                         | Contratos REST y gRPC documentados y utilizables.                                                    |
| RQ-03         | Ejecutar pruebas de carga con k6.                                                            | Medición de latencia p50, p95 y p99, peticiones por segundo y tasa de errores.                       |
| RC-02         | Revisar los cambios del repositorio y probar el frontend.                                    | Se conserva la interfaz; se verifica la adaptación del cliente a la nueva API.                       |
| RC-03         | Reconstruir la base de datos mediante migraciones.                                           | Migraciones reproducibles y normalización correcta.                                                  |

Las pruebas locales permitirán validar la lógica, los contratos y la persistencia. Sin embargo, será necesario realizar pruebas en un entorno real o representativo para evaluar la disponibilidad de las fuentes externas, la latencia de despliegue y el rendimiento con una carga realista.

---

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo      | Descripción                                                                               | Impacto                                                       | Acción                                                   |
| --- | --------- | ----------------------------------------------------------------------------------------- | ------------------------------------------------------------- | -------------------------------------------------------- |
| H-1 | Hipótesis | El portal municipal y AEMET seguirán ofreciendo los conjuntos de datos seleccionados.     | Posible pérdida de información si desaparecen.                | Supervisar su disponibilidad.                            |
| H-2 | Hipótesis | Los identificadores de los datos municipales serán suficientemente estables.              | Posibles duplicados o asociaciones incorrectas.               | Validar los identificadores durante la ingesta.          |
| R-1 | Riesgo    | Cambios inesperados en los formatos de los datos.                                         | Fallos de normalización.                                      | Implementar validaciones y tratamiento de errores.       |
| R-2 | Riesgo    | Indisponibilidad de una fuente externa.                                                   | Datos desactualizados.                                        | Conservar la última versión válida y generar alertas.    |
| R-3 | Riesgo    | Errores durante la migración de los datos existentes.                                     | Pérdida o alteración de información.                          | Comparar los datos antes de retirar las tablas antiguas. |
| R-4 | Riesgo    | Complejidad adicional por utilizar Python y Java.                                         | Mayor coste de mantenimiento.                                 | Separar claramente las responsabilidades.                |
| R-5 | Riesgo    | Complejidad de mantener REST y gRPC.                                                      | Mayor esfuerzo de desarrollo y pruebas.                       | Justificar ambos protocolos según sus consumidores.      |
| R-6 | Riesgo    | Consultas geoespaciales lentas.                                                           | Incumplimiento del requisito de rendimiento.                  | Optimizar índices y consultas PostGIS.                   |
| Q-1 | Pregunta  | ¿Se utilizará una instancia PostgreSQL independiente o una base de datos lógica separada? | Afecta al aislamiento y a la operación.                       | Evaluar la infraestructura disponible.                   |
| Q-2 | Pregunta  | ¿Cómo se coordinará la ingesta Python con el servicio Java?                               | Afecta al despliegue y mantenimiento.                         | Definir responsabilidades y comunicación.                |
| Q-3 | Pregunta  | ¿Qué periodicidad tendrá cada actualización?                                              | Afecta a la actualidad de los datos y al consumo de recursos. | Establecer frecuencias según cada conjunto de datos.     |
| Q-4 | Pregunta  | ¿Qué objetivos de disponibilidad y rendimiento se exigirán?                               | Dificulta evaluar el cumplimiento del diseño.                 | Definir umbrales tras las primeras pruebas.              |
| Q-5 | Pregunta  | ¿Qué datos de AEMET y del portal municipal se incorporarán?                               | Cobertura y actualización.                                    | Validar la selección con el cliente.                     |
| Q-6 | Pregunta  | ¿Cómo se autenticará el acceso directo?                                                   | Seguridad y disponibilidad.                                   | Acordar con el equipo de identidad.                      |
| Q-7 | Pregunta  | ¿Qué identidad estable utilizarán los consumidores del catálogo?                          | Integridad de asociaciones y filtros.                         | Acordar contratos con DD-006 y DD-007.                   |
| Q-8 | Pregunta  | ¿Qué estrategia de publicación, escritura y migraciones se utilizará?                     | Consistencia y operación.                                     | Concretar antes de implementar.                          |

Los riesgos prioritarios son los cambios en los datos externos, la indisponibilidad del proveedor, los errores de migración y el rendimiento de las consultas geoespaciales. Se deberán abordar antes de considerar finalizada la transición al nuevo microservicio.

---

## 12. Revisión y resultado

Propuesta pendiente de validación por el equipo y el cliente. Las decisiones principales se registrarán en los ADR correspondientes una vez aprobadas. Quedan por concretar la selección de datos municipales y meteorológicos, la autenticación y los contratos de integración, además de las cuestiones del apartado 11.
