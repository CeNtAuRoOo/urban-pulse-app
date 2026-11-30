

# DD-05 — Microservicio de contexto urbano con actualización periódica de datos.
| Metadato | Valor |
|---|---|
| Estado | Borrador |
| Autoría | Mario Fernández Calderón |
| Fecha / última revisión | 2026-11-19 |
| Iteración |1ª |
| Revisores | Miembros de UrbanPulse y el profesor |
| Enlaces | Issue #30: "Evaluación de alternativas para mejorar el acceso a los datos abiertos de contexto urbano" |

## 1. Resumen ejecutivo

[En 4–6 líneas: problema, solución propuesta, razón principal y principal riesgo.]

## 2. Contexto y problema

- **Situación actual verificable:** En el momento actual tenemos un módulo de contexto urbano basado en datos descargados del portal de Datos Abiertos del Ayuntamiento de Málaga. Estos datos no se actualizan periódicamente, pero han sido parcialmente normalizados y unificados en una misma tabla en la misma base de datos que el resto del sistema. Este modulo de contexto urbano utiliza PostGis para el almacenamiento de datos de geolocalización que brindan utilidad a estos datos en el sistema.
- **Problema:** La información de contexto urbano no es actualizada correctamente puesto que no se actualiza. Además, la base de datos presenta gran cantidad de tablas para diferentes tipos de objeto urbano que aglomeran la base de datos en el servicio de incidencias. 
- **Motivación:** Se realiza ahora puesto que ya se empieza a tener una implementación algo más completa del sistema y es momento de hacerlo escalable. Además esta necesidad de separación en microservicio se ha visto evidente tras la implementación del módulo de contexto urbano en el mismo servicio que incidencias. Urban Pulse trata de brindar el mejor servicio posible al usuario y es por ello que se está ante una oportunidad para mejorar la calidad de los datos proporcionados y la latencia de envío de estos.

## 3. Objetivos, no objetivos y alcance

**Objetivos**
- O1: Diseñar una arquitectura nueva para la gestión de los datos de contexto urbano en un nuevo microservicio separado de la funcionalidad principal de incidencias de UrbanPulse.
- O2: Implementar un sistema que mantenga los datos de contexto urbano del servidor actualizados correctamente de forma periódica y que sea lo suficientemente tolerante para resistir cambios en el formato de los datos o la presencia de estos.
- O3: Evaluar el sistema de comunicación a implementar entre el sistema de incidencias y el nuevo microservicio de contexto urbano.
- O4: Analizar la opción de separar las bases de datos para mantener el contexto urbano en una base de datos separada a la de incidencias, la principal.
- O5: Finalizar la implementación de un mejor módulo de contexto urbano puesto que el actual no cuenta con algunas funcionalidades como la separación por barrios o distritos de la ciudad malacitana.

**No objetivos**
- N1: No se aborda una revisión de los datos a utilizar para la aplicación. Los datos seguirán siendos aquellos brindados por Datos Abiertos del Ayuntamiento de Málaga a menos que se indique lo contrario por alguna situación excepcional.
- N2: No se aborda con este documento de diseño una modificación al "frontend" de la aplicación. 
- N3: No se aborda un sistema de modificación por parte de administradores de los datos en contexto urbano a menos que esta sea editando directamente los valores en las tablas de la base de datos puesto que no queda dentro del alcance de este documento. Se tratará de asegurar que los datos estén normalizados correctamente.

**Dentro del alcance:** Quedan alteradas las migraciones de flyway para la base de datos actual que tienen relación con contexto urbano. También queda alterada la base de datos actual puesto que los datos de contexto urbano serían migrados a otra alternativa o, en caso de elegir el mismo tipo de base de datos, a simplemente una base de datos nueva.  Se encuentra a su vez dentro del alcance la creación  del nuevo microservicio y la implementación de los nuevos protocolos de comunicación y la extinción de los antiguos. 
**Fuera del alcance:** Fuera del alcance queda el propio sistema de incidencias y la selección de los datos abiertos. Debe tenerse en cuenta también lo ya mencionado en el "no objetivo" número 2 y en el número 3.

## 4. Requisitos y drivers arquitectónicos

| ID | Tipo | Necesidad / escenario | Criterio de aceptación y evidencia | Prioridad |
|---|---|---|---|---|
| RF-01 | Funcional | Brindar al servicio del sistema un nuevo microservicio independiente para gestionar los datos de contexto urbano. | El servicio debe poder ejecutarse de forma independiente al resto del sistema. (Comprobable mediante una prueba de integración para comprobar la conexión con la base de datos para el contexto urbano. | Alta |
| RF-02 | Funcional | El sistema deberá poder obtener los datos de contexto urbano de los proveedores externos deseados y almacenar los datos en la base de datos. | El sistema puede descargar los datos del proveedor que se haya decidido y los datos serán normalizados correctamente. (Comprobable mediante una prueba de integración y pruebas de transformación) | Alta |
| RF-03 | Funcional | El sistema permitirá el acceso a la información de contexto urbano por otros servicios de la aplicación. Específicamente la conexión con el sistema de incidencias. | El servicio de incidencias puede consultar la información de contexto urbano a través de un protocolo de comunicación definido y documentado. (Comprobable mediante una prueba de integración) | Media |
| RF-04 | Funcional | El sistema será capaz de gestionar datos de geolocalización puesto que los datos descargados de contexto urbano contendrán información de geometría.| El sistema realiza la correcta gestión y traducción de formatos de los datos de geometría y localización, como podría ser la correcta gestión de datos "Geometry" de PostGis, como en la implementación actual de la aplicación, o  la traducción de formatos de, por ejemplo, EPSG:4326 a EPSG:25830. (Comprobable mediante pruebas geoespaciales: "geospatial testing") | Media |
| RF-05 | Funcional | El sistema será capaz de dar servicio al usuario acerca de la información disponible de contexto urbano aunque otros servicios no funcionen correctamente siempre y cuando sea posible la autenticación por parte del usuario y se mantenga la seguridad del servicio.| Se comprobará que el usuario puede consultar datos de contexto urbano incluso si otros servicios no están en funcionamiento. | Baja |
| RQ-01 | Resiliencia | El sistema será capaz de continuar su funcionamiento normal aunque reciba datos con campos inesperados o no pueda descargar ciertos archivos. Este funcionamiento quedará dentro de lo razonablemente posible. | El sistema realiza la descarga y normalización de los datos tratando correctamente cualquier  situación excepcional. (Comprobable mediante pruebas de integración y de transformación que utilicen datos con campos inesperados o fallos simulados de descarga) | Baja |
| RQ-02 | Mantenibilidad |Las conexiones del microservicio de contexto urbano deberán ser propiamente documentadas y ser simples de entender y utilizar. | Se comprobará mediante la documentación de la interfaz. | Media |
| RQ-03 | Rendimiento |El microservicio deberá poder responder a las peticiones rápidamente. | Se comprobará mediante el uso de una serie de métricas base que serán probadas también al final. (BORRADOR: FALTA CALCULO DE RENDIMIENTO PARA EL BACKEND) | Media |
| RC-01 | Restricción | Mantener la compatibilidad con los datos geoespaciales de los datos abiertos del Ayuntamiento de Málaga. | Se comprobará mediante los tests geoespaciales mencionados previamente. Además, habrá que comprobar efectivamente que el sistema permite consultar y almacenar estos datos. | Alta |
| RC-02 | Restricción de Alcance | No se modificará el frontend. | Se comprobará que la implementación no requiere cambios en los components del frontend ni se realizen "commits" en esa parte de la aplicación. | Baja 
| RC-03 | Restricción | Las modificaciones de la base de datos deberán ser reproducibles en los procesos de normalización de los datos descargados. | Se comprobará con los tests de integración mencionados en los requisitos funcionales. | Alta |

## 5. Arquitectura actual y dependencias

- **C4 Contexto/Contenedores:** https://github.com/CeNtAuRoOo/urban-pulse-app/blob/main/docs/diagrams/images
- **Flujo actual:** Se obtienen los datos y estos son normalizados. Tras esta normalización se almacenan en la base de datos general de incidencias. De esta manera cuando un usuario solicita la información el sistema de incidencias consulta la base de datos de incidencia y le entrega al usuario como respuesta la información de contexto urbano.
- **Dependencias y restricciones:** Se depende del servicio provisto por el Ayuntamiento de Málaga y su portal de Datos Abiertos.

## 6. Alternativas consideradas

 

| Alternativas de protocolos de comunicación | Descripción | Ventajas | Inconvenientes / riesgos | Evidencia disponible |
|---|---|---|---|---|
|Implementación híbrida de gRPC y REST | Se implementaría un protocolo de comunicación entre el servicio de incidencias y el servicio de contexto urbano mediante gRPC, pero se implementaría también un endpoint en el servicio de contexto urbano para las llamadas que no estén relacionadas con el servicio de incidencias. Este endpoint estaría implementado mediante REST y lo usaría directamente el usuario. | Optimiza el sistema puesto que las llamadas no tendrían que pasar por el sistema de incidencias a menos que tengan que ver con este y también mejoraría la comunicación interna entre servicios. | Presenta posiblemente un riesgo de seguridad puesto que el usuario tendría un servicio más expuesto a este. Además presenta mayor complejidad que otras opciones puesto que requiere implementación de tanto gRPC como de REST. | Los requisitos RF-03 y RQ-03 señalan que el sistema deberá ser eficiente y otros servicios deberán poder acceder a los datos de contexto urbano. El RF-05 urge al sistema a permitir un cierto nivel de funcionalidad para el usuario incluso si otros sistemas no están en funcionamiento.  |
| Implementación de gRPC | Se implementaría un protocolo de comunicación entre el servicio de incidencias y el servicio de contexto urbano que utilizase gRPC. Todos los traspasos de datos de contexto urbano se realizarían por esta vía. | La principal ventaja respecto a las implementaciones híbridas es la simplicidad. Además, es una perfecta oportunidad para aprender a utilizar este protocolo. | Los principales inconvenientes son la mayor complejidad de implementación respecto a mantener el uso de REST Api y el desconocimiento del equipo de desarrollo acerca de gRPC. Es también un inconveniente que toda solicitud de datos de contexto urbano debería pasar a través del servicio de incidencias, incluso si no tiene relación con incidencias. | Por el RF-05 si no mantenemos una vía directa para el usuario este no podría acceder a la información si servicios como el de incidencia tienen problemas.  |
| Implementación híbrida de connectRPC y REST o solamente de connectRPC | La implementación sería la misma que la implementación híbrida de gRPC y de REST, pero utilizaría connectRPC en vez de gRPC.| Utilizaría un protocolo de comunicación más moderno de más facilidad de uso para el frontend que soporta más funcionalidades Web. | ConnectRPC no tiene tanta trayectoria de desarrollo como gRPC por lo que tengo entendido.  | Puede ser interesante para el RQ-02 puesto que se entendería mejor el sistema y sería posiblemente más mantenible. |
| Mantener la implementación únicamente mediante REST |Se sigue utilizando REST para las comunicaciones entre servicios. | Facilidad de implementación. | No obtendríamos ninguna mejora en eficiencia y tendríamos que usar REST entre servicios. | Tal vez no cumple correctamente con el RQ-03 de rendimiento. |

| Alternativas de tecnologías para la implementación | Descripción | Ventajas | Inconvenientes / riesgos | Evidencia disponible |
|---|---|---|---|---|
|Implementación mediante Python para la descarga de los datos y C++ para la implementación de la lógica del servicio. | Se utilizaría Python para obtener los datos del portal de Datos Abiertos del Ayuntamiento de Málaga y relaizar su procesamiento inicial y su normalización e inserción en la base de datos elegida. La lógica del microservicio se dejaría a una implementación en C++ con interfaces de comunicación. |Python es un lenguaje ideal para el manejo de datos y en este caso es perfecto para este tipo de tareas por su especialización en descarga, transformación y procesamiento. Además C++ nos brinda un gran rendimiento y un control quirúrgico de la ejecución del servicio. | La combinación de los dos lenguajes trae una gran complejidad para el proyecto y C++ es mucho más complejo que otras opciones. Además realmente C++ podría no ser de gran utilidad puesto que no se requieren muchas tareas de procesamiento en el propio microservicio. | RQ-03 señala que el rendimiento es importante por lo que considerar C++ no es una locura. Especialmente cuando el rendimiento base del que partimos ya era bastante bueno y mejorarlo puede resultar difícil. RF-02 justifica que utilicemos Python para descarga. |
| Implementación mediante Python para la descarga de los datos y Java con Spring Boot para la implementación de la lógica del servicio. | Se utilizaría Python para lo mencionado en la anterior propuesta, pero se mantiene Spring Boot para las interfaces de comunicación y la lógica del microservicio. | La arquitectura de Spring Boot es perfecta para desarrollar microservicios y la programación orientada a objetos con Java es útil para manejar los tipos de contexto urbano. | La utilización de dos lenguajes implica mantener los dos entornos diferentes funcionando. Además, Spring Boot es algo más pesado que otras alternativas. | RF-01 y RQ-02 favorecen la arquitectura de esta forma modular. |
| Implementación completa mediante Python | Se implementarían también las interfaces de comunicación mediante Python con librerías para el procesamiento de los datos de geolocalización. | Permite un único lenguaje y además Python es perfecto para el manejo de los datos. | El rendimiento de Python es inferior al de otros lenguajes ya mencionados. | Deberá comprobarse el rendimiento nuevo para comprobar si se cumple el RQ-03. Se debe mencionar que RQ-02 favorece la simplicidad documental. |

| Alternativas para el almacenamiento de los datos de contexto urbano | Descripción | Ventajas | Inconvenientes / riesgos | Evidencia disponible |
|---|---|---|---|---|
| Uso de PostGIS y JSONB | Se implementa una base de datos relacional con propiedades específicas para cada tipo de contexto urbano almacenadas en formato JSON. | PostGIS incorpora muchas funcionalidades de geometría que ya se utilizan en el sistema actual. Además el uso de JSONB ayudaría   a reducir la cantidad de tablas introduciendo las propiedades específicas como elementos del JSONB. | JSONB no tendría un esquema de columnas estricto por lo que puede ser más difícil de utilizar estas propiedades o parámetros y la lectura de estos es más complicada. Además Postgre con PostGIS es más pesado. | Importante para la RC-01 puesto que los datos del Ayuntamiento de Málaga se pueden cargar fácilmente en PostGIS. También influye la RF-04 para la gestión de datos de geometría. |
| Uso de PostGIS | Se utiliza una base de datos relacional con tablas específicas para cada tipo de contexto urbano y una tabla completa con claves foráneas a las otras. | Rígida de uso y permite las funcionalidades de geometría de PostGIS. | Creación de muchas tablas que en caso de cambio del formato de los datos puede ser un problema. Además muchos de los campos son de muy reducida utilidad en la aplicación por lo que la utilidad de muchas de estas subpropiedades es debatible. | Se cumple la RC-01 perfectamente, pero el RQ-01 de resiliencia es muy difícil de cumplir puesto que las tablas son muy sensibles a cambios de propiedades. |
| Uso de MongoDB | Crear tablas documentales para el contexto urbano. | Gran flexibilidad para los atributos y gran capacidad de adaptación a cambios. | Difícil de utilizar cuando se requiere una normalización estricta y habría que buscar una solución para almacenar los valores de geometría. | El RF-04 y el RQ-01 de resiliencia complican el uso de MongoDB ya que se necesitan funciones de geometría y se indica que se necesita una normalización de los datos igualmente.  |

**Criterios de comparación:** Los principales criterios de comparación serán la resiliencia, la latencia y la complejidad de implementación. Lo más prioritario es que el sistema responda rápidamente y trabaje con datos dispares correctamente. También se tendrá en cuenta la integración del frontend y el resto de microservicios con el microservicio de contexto urbano y la disponibilidad de este.
**Elección propuesta y justificación:** Tras haber considerado las diversas opciones presentadas en aqueste documento se ha procedido a la elección de la siguiente opción:

Se desarrollará un microservicio independiente al servicio principal de incidencias. Este microservicio se centrará en el manejo y obtención de los datos de contexto urbano y la lógica de este se implementará mediante Java y Spring Boot. Además, se utilizará un componente para el proceso de obtención, normalización e inserción en la base de datos de la información de contexto urbano mediante Python.
El almacenamiento en dicha base de datos se realizará utilizando PostGIS con JSONB para las propiedades variables del conjunto de los datos.
Para la comunicación y distribución de estos datos para la utilización de estos se implementará una arquitectura híbrida que utilice REST para el acceso de parte directa desde el frontend a la información de contexto urbano y el uso de gRPC para la comunicación interna entre servicios.
Esta propuesta está determinada por la búsqueda de un equilibrio entre eficiencia y complejidad de desarrollo, pero especialmente está fuertemente marcada por una apuesta por la resiliencia y la disponibilidad de la aplicación.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

- **Contexto (L1):** Sin cambios.
- **Contenedores (L2):** Se incluye el contenedor diferenciado de microservicio de contexto urbano: (https://github.com/CeNtAuRoOo/urban-pulse-app/blob/documentacion-design-document-contexto-urbano/docs/diagrams/images/DD-005-propuesta-c4-containers.svg)
- **Componentes (L3):** Se identifican tres responsabilidades principales dentro de la nueva solución:
API de contexto urbano: componente desarrollado con Spring Boot responsable de exponer los datos mediante REST y gRPC, gestionar las peticiones y aplicar las reglas de acceso.
Gestor de persistencia: responsable de consultar y almacenar la información de contexto urbano en PostgreSQL con PostGIS y JSONB, incluyendo las operaciones geoespaciales.
Proceso de ingesta: componente desarrollado en Python que obtiene los datos del proveedor externo, realiza las transformaciones necesarias y los inserta o actualiza en la base de datos.
- **Secuencias / flujo de eventos:**
El proceso de ingesta obtiene los datos disponibles del portal de Datos Abiertos del Ayuntamiento de Málaga.
Los datos descargados pasan por un proceso de validación, transformación y normalización.
Los datos válidos se insertan o actualizan en la base de datos del microservicio.
El proceso registra el resultado de la actualización, incluyendo posibles errores o conjuntos de datos no procesados.
Cuando el frontend necesita información de contexto urbano, realiza una petición REST al microservicio.
Cuando el servicio de incidencias necesita consultar información de contexto urbano, realiza una petición gRPC.
El microservicio consulta su propia base de datos y devuelve la información solicitada a través de la interfaz correspondiente.

### 7.2. Interfaces y contratos

Las interfaces deberán ofrecer operaciones orientadas a las necesidades
de los consumidores, sin exponer directamente el esquema interno de la
base de datos.

#### 7.2.1. API REST propuesta

  ----------------------------------------------------------------------------------------------
  Método                  Ruta propuesta                                 Descripción
  ----------------------- ---------------------------------------------- -----------------------
  GET                     `/api/v1/urban-context/datasets`               Obtener el catálogo de
                                                                         conjuntos de datos
                                                                         disponibles.

  GET                     `/api/v1/urban-context/datasets/{datasetId}`   Obtener información de
                                                                         un conjunto de datos.

  GET                     `/api/v1/urban-context/features`               Consultar elementos
                                                                         urbanos aplicando
                                                                         filtros.

  GET                     `/api/v1/urban-context/features/{featureId}`   Obtener un elemento
                                                                         urbano por su
                                                                         identificador.

  GET                     `/api/v1/urban-context/neighborhoods`          Consultar barrios
                                                                         disponibles.

  GET                     `/api/v1/urban-context/districts`              Consultar distritos
                                                                         disponibles.

  GET                     `/api/v1/urban-context/areas/lookup`           Obtener el barrio o
                                                                         distrito asociado a una
                                                                         posición, si existe esa
                                                                         relación en los datos.

  GET                     `/actuator/health`                             Comprobar el estado de
                                                                         salud del servicio,
                                                                         según la configuración
                                                                         de Spring Boot
                                                                         Actuator.
  ----------------------------------------------------------------------------------------------

Los filtros geográficos deberán definirse de forma explícita. Por
ejemplo, se podrá permitir filtrar por identificador de conjunto de
datos, tipo de elemento, área geográfica o proximidad a una coordenada.
Los parámetros exactos y sus límites deberán definirse en el contrato
final.

#### 7.2.2. API gRPC propuesta

Se propone definir un servicio gRPC con operaciones equivalentes a las
consultas internas más habituales. Como mínimo, se deberán evaluar:

-   `GetFeature`: obtener un elemento por identificador.
-   `SearchFeatures`: buscar elementos aplicando filtros.
-   `ListDatasets`: listar los conjuntos de datos disponibles.
-   `LookupAdministrativeArea`: identificar el barrio o distrito
    asociado a una posición, si la información está disponible.

Los nombres son orientativos. Los mensajes Protocol Buffers deberán
definir tipos, campos opcionales, paginación, límites y códigos de
error.

### 7.3. Modelo y gestión de datos

La base de datos del microservicio será independiente de la base de
datos del servicio de incidencias.

La opción propuesta es PostgreSQL con PostGIS. El uso de JSONB se
limitará a atributos variables o específicos de los conjuntos de datos,
manteniendo en columnas relacionales aquellos campos que requieran
integridad, indexación o consulta frecuente.

El microservicio de contexto urbano será el único propietario de los
datos urbanos normalizados. Los demás servicios accederán a ellos
mediante las interfaces definidas.

La normalización deberá definir cómo se identifica un elemento de forma
estable. Cuando la fuente proporcione un identificador fiable, se
conservará como identificador de origen.

### 7.4. Fallos, concurrencia y resiliencia

El sistema deberá mantener la disponibilidad de la última versión válida
de los datos aunque falle una ejecución de ingesta.

Ante un fallo de conexión, timeout, respuesta HTTP no satisfactoria o
fichero incompleto:

-   La ejecución se marcará como fallida.
-   Se registrará el motivo del error.
-   Se aplicarán reintentos limitados con espera incremental para
    errores transitorios.
-   No se sustituirán los datos válidos existentes por datos
    incompletos.
-   Se generará una alerta si se supera el umbral de fallos o de
    antigüedad de los datos.

El proceso de normalización deberá validar la estructura recibida. Si
aparecen campos nuevos, se deberá decidir si pueden conservarse como
atributos adicionales o si requieren adaptar el modelo.

Si desaparecen campos obligatorios, cambian tipos incompatibles o las
geometrías no pueden interpretarse, el conjunto afectado deberá
rechazarse o ponerse en cuarentena. El comportamiento exacto dependerá
de la criticidad del campo y deberá dalmente válida
sobrescriba el conjunto de datos vigente.


### 7.5. Seguridad

La seguridad deberá seguir las políticas y mecanismos ya establecidos en
UrbanPulse.

Las interfaces no deberán quedar expuestas sin protección. Se integrarán
con el mecanismo de autenticación y autorización utilizado por el resto
de la plataforma.

Se deberán definir los permisos necesarios para:

-   Consultar el catálogo de conjuntos de datos.
-   Consultar elementos urbanos.
-   Acceder a información administrativa o geográfica.
-   Ejecutar o supervisar procesos de ingesta, si se expone alguna
    operación operativa.

Los consumidores internos, como el servicio de incidencias, deberán
autenticarse mediante el mecanismo de comunicación entre servicios
definido por la plataforma.

Las credenciales de base de datos, tokens y otros secretos se
gestionarán mediante el mecanismo seguro de configuración de la
infraestructura. No se almacenarán en el repositorio ni se incluirán en
imágenes de contenedor.

Se separará la configuración por entorno y se evitará incluir valores
sensibles en logs.

### 7.6. Operación y despliegue

El microservicio se desplegará de forma independiente del servicio de
incidencias. Se recomienda empaquetar la API y el proceso de ingesta en
unidades desplegables diferenciadas cuando sus necesidades de escalado,
ejecución o disponibilidad sean distintas.

La base de datos PostGIS será un recurso persistente propio del
servicio. Su ubicación y operación deberán seguir los estándares de
infraestructura de UrbanPulse.

Se deberán exponer comprobaciones diferenciadas:

-   **Liveness:** indica si el proceso está vivo y puede continuar
    ejecutándose.
-   **Readiness:** indica si el servicio está preparado para recibir
    peticiones.
-   **Estado de ingesta:** indica la fecha y resultado de la última
    ejecución por conjunto de datos.

Una indisponibilidad temporal de la fuente municipal no debería hacer
que la API de consulta deje de estar preparada si existe una versión
válida de los datos y la base de datos está operativa.

## 8. Decisiones y trade-offs

Las decisiones de esta sección recogen la arquitectura propuesta para extraer el contexto urbano del servicio de incidencias y gestionarlo mediante un microservicio independiente. Todas las decisiones se consideran propuestas pendientes de validación, salvo aquellas que el equipo confirme expresamente durante la revisión del diseño.

| Decisión propuesta | Beneficio | Coste / consecuencia | ¿Requiere ADR? |
|---|---|---|---|
| Separar el contexto urbano del servicio de incidencias mediante un microservicio independiente. | Desacopla dos dominios distintos, permite evolucionar el contexto urbano de forma autónoma y evita que incidencias sea responsable de mantener estos datos. | Añade un servicio que desplegar, monitorizar, proteger y mantener. Requiere adaptar los consumidores actuales y planificar la migración. | Sí. Registrar la decisión de extracción y sus límites de responsabilidad. |
| Mantener una base de datos propia para el contexto urbano. | Aísla la propiedad y el ciclo de vida de los datos urbanos, reduce el acoplamiento con la base de datos de incidencias y facilita la evolución del modelo. | Añade tareas de operación, copias de seguridad, migraciones, monitorización y gestión de conexiones para una base de datos adicional. | Sí. Registrar la separación de persistencia y las responsabilidades de cada servicio. |
| Utilizar PostgreSQL con PostGIS como tecnología de persistencia. | Proporciona soporte nativo para geometrías y consultas espaciales, alineándose con los datos geográficos del Ayuntamiento de Málaga y con las necesidades del dominio. | Requiere gestionar CRS, índices espaciales, validez de geometrías y rendimiento de las consultas geoespaciales. | Sí, si PostGIS no está ya establecido como estándar tecnológico del proyecto; en cualquier caso, documentar la decisión. |
| Combinar columnas relacionales con JSONB para atributos variables. | Permite mantener estructurados los campos comunes y conservar atributos específicos de los distintos conjuntos de datos sin forzar un esquema rígido para todos ellos. | Puede complicar las consultas, validaciones e indexación si se abusa de JSONB. Es necesario definir qué atributos deben ser columnas y cuáles pueden permanecer en JSONB. | Sí, si condiciona el modelo de persistencia; documentar los criterios de uso. |
| Utilizar Python para descarga y normalización, y Java con Spring Boot para la API y la lógica de consulta. | Aprovecha el ecosistema Python para procesamiento de datos y permite implementar la API con una tecnología adecuada para servicios backend. Separa el procesamiento de ingesta de las consultas de los consumidores. | Mantiene dos lenguajes y entornos de ejecución. Exige definir con precisión la frontera entre ambos componentes, el formato de intercambio y la responsabilidad de escritura en la base de datos. | Sí. Registrar la distribución de responsabilidades y el mecanismo de integración entre los componentes. |
| Adoptar una comunicación híbrida: REST para acceso HTTP y gRPC para comunicación interna entre servicios. | REST facilita la interoperabilidad con clientes HTTP y herramientas habituales; gRPC proporciona contratos tipados para llamadas internas entre microservicios. | Se deben mantener, documentar, versionar y probar dos interfaces. Puede introducir complejidad innecesaria si no existen consumidores reales para ambas. | Sí. Registrar los consumidores previstos y justificar la necesidad de cada interfaz. |
| Mantener la última versión válida de los datos mientras se procesa una actualización nueva. | Evita que una descarga incompleta, un cambio inesperado en el origen o un fallo de normalización deje el catálogo vacío o parcialmente actualizado. | Requiere un mecanismo de carga temporal, validación y publicación controlada de la nueva versión. Puede aumentar temporalmente el almacenamiento utilizado. | Sí, si se adopta un mecanismo específico de versionado o activación; documentar la estrategia de actualización. |
| Automatizar la ingesta mediante un planificador y permitir configurar la periodicidad por conjunto de datos. | Reduce la obsolescencia de la información y permite adaptar la frecuencia de actualización a las características de cada recurso municipal. | Requiere gestionar ejecuciones concurrentes, reintentos, fallos, alertas y configuración operativa. La periodicidad debe basarse en la frecuencia real de publicación de cada fuente. | No necesariamente. Registrar la política operativa y los intervalos acordados. |
| Gestionar el esquema de base de datos mediante migraciones versionadas y reproducibles. | Facilita desplegar el servicio en distintos entornos, revisar los cambios y reconstruir la base de datos de forma controlada. | Añade disciplina y trabajo en cada cambio de esquema. Las migraciones deben probarse y coordinarse con las versiones del servicio. | No necesariamente si ya existe un estándar de migraciones en UrbanPulse; registrar la herramienta y las convenciones adoptadas. |
| Exponer consultas de contexto urbano mediante contratos estables y evitar el acceso directo de otros servicios a las tablas. | Protege la independencia del modelo interno y permite evolucionar la persistencia sin modificar directamente a todos los consumidores. | Requiere diseñar, versionar y mantener contratos de API. Las consultas deben cubrir las necesidades reales de los consumidores. | Sí, si introduce un contrato de integración nuevo o modifica los existentes. |
| Incorporar métricas, logs estructurados, comprobaciones de salud y alertas para la ingesta. | Permite detectar datos desactualizados, fallos de descarga, errores de normalización y degradación del servicio antes de que afecten a los consumidores. | Aumenta el trabajo inicial de instrumentación y requiere definir responsables, umbrales y procedimientos de respuesta. | No necesariamente. Documentar los requisitos de observabilidad y las alertas acordadas. |

### 8.1. Justificación de las decisiones principales

**Separación del servicio y de la persistencia.**

El contexto urbano tiene un ciclo de vida distinto al de las incidencias: obtiene datos de fuentes externas, los normaliza y los actualiza periódicamente. Mantener estas responsabilidades dentro del servicio de incidencias provoca acoplamiento entre dominios. La extracción permite que incidencias consuma los datos mediante un contrato, sin gestionar directamente su almacenamiento ni su actualización.

**PostgreSQL y PostGIS.**

La información gestionada contiene geometrías y requiere búsquedas espaciales. PostGIS permite mantener los datos geográficos en una base de datos relacional y ejecutar consultas espaciales sin introducir una tecnología documental adicional como almacén principal. JSONB se utilizará de forma selectiva para atributos variables, no como sustituto indiscriminado del modelo relacional.

**Separación entre ingesta y API.**

La descarga y normalización tienen necesidades distintas de las consultas en línea. Separarlas permite ejecutar y escalar los procesos de ingesta sin afectar directamente a la disponibilidad de la API. La propuesta Python + Java debe validarse frente a la capacidad real del equipo para mantener dos entornos tecnológicos.

**Comunicación REST y gRPC.**

La combinación ofrece flexibilidad, pero implica mantener dos contratos. Antes de aprobarla, se deberán identificar los consumidores concretos de cada interfaz. Si todos los consumidores pueden utilizar una única tecnología sin perjuicio relevante, deberá preferirse la opción más sencilla.

**Actualización segura de datos.**

El servicio no deberá sustituir los datos vigentes hasta que la nueva descarga haya sido validada y esté lista para publicarse. Así, los fallos de una ejecución no afectan a la última versión válida disponible para consulta.

### 8.2. Compromisos y consecuencias globales

La propuesta prioriza la separación de responsabilidades, la trazabilidad de la ingesta y la capacidad de consulta geoespacial frente a mantener la solución actual con menos componentes.

Los principales costes asumidos son:

- Mayor número de componentes desplegables y monitorizables.
- Necesidad de adaptar el servicio de incidencias para consumir una API.
- Migración inicial de datos y retirada controlada de las tablas antiguas.
- Mantenimiento de los procesos Python y del servicio Java.
- Mantenimiento de contratos REST y gRPC, si finalmente se mantienen ambos.
- Operación de una base de datos independiente con sus copias de seguridad y migraciones.

La complejidad adicional se considera justificada si el contexto urbano va a ser utilizado por más de un consumidor o necesita evolucionar con independencia del servicio de incidencias. Si estos supuestos no se confirman, se deberá revisar el alcance de la extracción y evitar introducir componentes que no aporten valor suficiente.

### 8.3. Decisiones pendientes de confirmación

Antes de aprobar este apartado, el equipo deberá resolver:

1. Si la base de datos será una instancia independiente o una base de datos lógica independiente dentro de la infraestructura PostgreSQL existente.
2. Si Python será un proceso desplegable independiente o una tarea ejecutada bajo coordinación del servicio Java.
3. Qué componente será el único responsable de escribir en la base de datos.
4. Qué consumidores necesitan REST y cuáles necesitan gRPC.
5. Qué estrategia concreta se utilizará para publicar una nueva versión de los datos sin interrumpir las consultas.
6. Qué herramienta de migraciones se utilizará, de acuerdo con los estándares del proyecto.
7. Qué periodicidad de actualización se asignará a cada conjunto de datos.
8. Qué objetivos de disponibilidad, recuperación y antigüedad máxima de los datos se exigirán al servicio.

### 8.4. Registro de ADR propuesto

| ADR | Título propuesto | Estado |
|---|---|---|
| ADR-001 | Extracción del contexto urbano como microservicio independiente | Pendiente de aprobación |
| ADR-002 | Persistencia independiente con PostgreSQL y PostGIS | Pendiente de aprobación |
| ADR-003 | Separación tecnológica entre ingesta Python y API Java/Spring Boot | Pendiente de aprobación |
| ADR-004 | Estrategia de comunicación REST y gRPC | Pendiente de aprobación |
| ADR-005 | Actualización versionada y conservación de la última versión válida | Pendiente de aprobación |

Los identificadores ADR son una propuesta de organización documental. Antes de incorporarlos al repositorio se deberá comprobar que no estén ya asignados a otras decisiones del proyecto.

## 9. Plan de implementación y migración

La implementación se realizará de forma incremental para reducir riesgos y evitar interrupciones en el servicio de incidencias.

1. **Preparación:** crear la nueva base de datos PostgreSQL/PostGIS y configurar las migraciones.
2. **Ingesta:** implementar en Python la descarga, normalización, validación y almacenamiento periódico de los datos.
3. **Microservicio:** desarrollar la API Java con Spring Boot, incluyendo las interfaces REST y gRPC.
4. **Integración:** adaptar el servicio de incidencias para consultar los datos mediante gRPC y habilitar el acceso REST correspondiente.
5. **Migración:** trasladar los datos existentes y comprobar que se conservan los identificadores, atributos y geometrías.
6. **Despliegue:** desplegar el nuevo servicio, verificar su funcionamiento y retirar progresivamente las tablas antiguas.

**Pruebas y transición:** se comprobará que las consultas del nuevo servicio ofrecen resultados equivalentes a los anteriores y que el frontend continúa funcionando sin modificaciones.

**Plan de reversión:** si aparecen errores durante la migración, se podrá recuperar temporalmente la configuración anterior, manteniendo las tablas antiguas hasta confirmar la estabilidad del nuevo servicio.

**Dependencias:** portal de Datos Abiertos del Ayuntamiento de Málaga, infraestructura de despliegue y adaptación del servicio de incidencias.

**Impacto en versiones anteriores:** será necesario adaptar el servicio de incidencias para utilizar el nuevo microservicio, procurando mantener la compatibilidad con el frontend.

---

## 10. Estrategia de verificación y evaluación

Se realizarán pruebas funcionales, de integración, geoespaciales, de resiliencia y de rendimiento para comprobar el cumplimiento de los requisitos.

| Requisito | Prueba / experimento | Métrica / evidencia esperada |
|---|---|---|
| RF-01 | Desplegar el microservicio independientemente. | Arranque correcto y conexión con su propia base de datos. |
| RF-02 | Descargar y normalizar datos municipales. | Datos almacenados correctamente y pruebas de transformación satisfactorias. |
| RF-03 | Consultar desde incidencias mediante gRPC. | Respuestas correctas y pruebas de integración satisfactorias. |
| RF-04 / RC-01 | Realizar pruebas de almacenamiento y consultas geoespaciales. | Geometrías y sistemas de referencia correctamente interpretados. |
| RF-05 | Consultar mediante REST con el servicio de incidencias detenido. | El acceso al contexto urbano continúa funcionando. |
| RQ-01 | Simular fallos de descarga y cambios inesperados en los datos. | Se conservan los últimos datos válidos y los errores quedan registrados. |
| RQ-02 | Revisar y probar la documentación de las interfaces. | Contratos REST y gRPC documentados y utilizables. |
| RQ-03 | Ejecutar pruebas de carga con k6. | Medición de latencia p50, p95 y p99, peticiones por segundo y tasa de errores. |
| RC-02 | Revisar los cambios del repositorio y probar el frontend. | No se requieren modificaciones en sus componentes. |
| RC-03 | Reconstruir la base de datos mediante migraciones. | Migraciones reproducibles y normalización correcta. |

Las pruebas locales permitirán validar la lógica, los contratos y la persistencia. Sin embargo, será necesario realizar pruebas en un entorno real o representativo para evaluar la disponibilidad del proveedor municipal, la latencia de despliegue y el rendimiento con una carga realista.

---

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID | Tipo | Descripción | Impacto | Acción |
|---|---|---|---|---|
| H-1 | Hipótesis | El portal municipal seguirá ofreciendo los conjuntos de datos necesarios. | Posible pérdida de información si desaparecen. | Supervisar su disponibilidad. |
| H-2 | Hipótesis | Los identificadores de los datos municipales serán suficientemente estables. | Posibles duplicados o asociaciones incorrectas. | Validar los identificadores durante la ingesta. |
| R-1 | Riesgo | Cambios inesperados en los formatos de los datos. | Fallos de normalización. | Implementar validaciones y tratamiento de errores. |
| R-2 | Riesgo | Indisponibilidad del proveedor municipal. | Datos desactualizados. | Conservar la última versión válida y generar alertas. |
| R-3 | Riesgo | Errores durante la migración de los datos existentes. | Pérdida o alteración de información. | Comparar los datos antes de retirar las tablas antiguas. |
| R-4 | Riesgo | Complejidad adicional por utilizar Python y Java. | Mayor coste de mantenimiento. | Separar claramente las responsabilidades. |
| R-5 | Riesgo | Complejidad de mantener REST y gRPC. | Mayor esfuerzo de desarrollo y pruebas. | Justificar ambos protocolos según sus consumidores. |
| R-6 | Riesgo | Consultas geoespaciales lentas. | Incumplimiento del requisito de rendimiento. | Optimizar índices y consultas PostGIS. |
| Q-1 | Pregunta | ¿Se utilizará una instancia PostgreSQL independiente o una base de datos lógica separada? | Afecta al aislamiento y a la operación. | Evaluar la infraestructura disponible. |
| Q-2 | Pregunta | ¿Cómo se coordinará la ingesta Python con el servicio Java? | Afecta al despliegue y mantenimiento. | Definir responsabilidades y comunicación. |
| Q-3 | Pregunta | ¿Qué periodicidad tendrá cada actualización? | Afecta a la actualidad de los datos y al consumo de recursos. | Establecer frecuencias según cada conjunto de datos. |
| Q-4 | Pregunta | ¿Qué objetivos de disponibilidad y rendimiento se exigirán? | Dificulta evaluar el cumplimiento del diseño. | Definir umbrales tras las primeras pruebas. |

Los riesgos prioritarios son los cambios en los datos externos, la indisponibilidad del proveedor, los errores de migración y el rendimiento de las consultas geoespaciales. Se deberán abordar antes de considerar finalizada la transición al nuevo microservicio.

---

## 12. Revisión y resultado

- **Comentarios de revisión:** Pendientes de revisión por parte de los miembros de UrbanPulse y el profesor.
- **Resolución:** Borrador pendiente de aprobación.
- **Decisiones registradas:** Se propone registrar las decisiones arquitectónicas principales mediante los ADR indicados en el apartado 8.
- **Diferencias observadas tras implementar:** Pendientes de documentar una vez finalizada la implementación, indicando los cambios respecto al diseño inicial y su justificación.

## Checklist de aprobación

- [ ] Problema y alcance delimitados.
- [ ] Drivers y restricciones documentados, sin atribuir al enunciado requisitos inexistentes.
- [ ] Al menos dos alternativas comparadas o justificación de por qué no hay alternativas viables.
- [ ] Diagramas, datos y contratos coherentes.
- [ ] Fallos, seguridad, operación y costes considerados en proporción al cambio.
- [ ] Criterios de aceptación verificables y plan de pruebas reproducible.
- [ ] Riesgos y cuestiones abiertas explícitos.
- [ ] Revisión técnica realizada; ADR enlazados cuando corresponde.
