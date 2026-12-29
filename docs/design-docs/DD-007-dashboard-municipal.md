# DD-007 — Dashboard de gestión municipal de incidencias

| Metadato                | Valor                                                                                                                                                                                                                                                                                                                                                                                  |
| ----------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Estado                  | Borrador                                                                                                                                                                                                                                                                                                                                                                               |
| Autoría                 | Grupo 18 — Mario Polaino Blanco                                                                                                                                                                                                                                                                                                                                                        |
| Fecha / última revisión | 2026-11-30                                                                                                                                                                                                                                                                                                                                                                             |
| Iteración               | Iteración 2 — Evolución funcional y arquitectónica de UrbanPulse — fase de diseño                                                                                                                                                                                                                                                                                                      |
| Revisores               | Miembros de UrbanPulse y el profesor                                                                                                                                                                                                                                                                                                                                                   |
| Enlaces                 | [DD-005](DD-005-contexto-urbano.md), [DD-006](DD-006-duplicados.md), [DD-009](DD-009-auditoría.md), [Arquitectura](../architecture.md), [C4](../diagrams/README.md), [DD-004](DD-004-territorio.md), [ADR-017](../adr/ADR-017-mapas-provinciales-privacidad.md), [ADR-009](../adr/ADR-009-rbac-departamentos-equipos.md), [OpenAPI](../api/backend/base-openapi.yaml), [Pendientes](../pending.md). |

## 1. Resumen ejecutivo

UrbanPulse ya dispone de un mapa provincial, listados y filtros, pero no de una pantalla que reúna la información necesaria para gestionar las incidencias. Proponemos sustituir el inicio del personal municipal por un dashboard con mapa, indicadores y listado, conservando el inicio ciudadano. Reutilizaremos Expo, Leaflet 1.9.4 y OpenStreetMap; las estadísticas se calcularán en el backend Spring Boot. No añadiremos un microservicio de analítica para esta funcionalidad. Habrá que garantizar que las tres vistas respetan los mismos filtros y permisos, especialmente en el caso de los técnicos.

## 2. Contexto y problema

Al redactar la propuesta, la pantalla de demostración mostraba cinco avisos recientes o pendientes. Tras adaptar el cliente a la separación de `Report` e `Incident` introducida por la PR #34, el [inicio](../../frontend/src/app/index.tsx) abre la bandeja correspondiente a los permisos. El [visor](../../frontend/src/features/territory/map.tsx) combina contorno local y [callejero opcional](../../frontend/src/maps/document.ts), filtros de estado y categoría, agrupaciones, ficha, contador y listado. Las estadísticas operativas de esta propuesta siguen marcadas como `future`. Las de auditoría pertenecen a otro servicio.

La información operativa está repartida entre pantallas. El dashboard permitirá consultar en una misma vista la carga de trabajo, su distribución y evolución. La ampliación solicitada por el profesor incluye a operadores y técnicos. Debemos respetar la distinción entre reportes y expedientes, la privacidad del mapa y el ámbito de cada perfil. La bandeja técnica ya aplica la autorización del trabajo. Los filtros de distrito siguen sujetos a [F03](../pending.md#f03).

El [DD-005](DD-005-contexto-urbano.md) aborda la disponibilidad de datos de barrios y distritos; el [DD-006](DD-006-duplicados.md) contempla la selección y asociación de activos desde el mapa. El dashboard de auditoría definido en [DD-009](DD-009-auditoría.md) tendrá otra finalidad: consultar acontecimientos históricos, no calcular la carga operativa a partir del número de eventos.

## 3. Objetivos, no objetivos y alcance

**Objetivos**

- O1. Sustituir la pantalla de inicio del personal municipal por un dashboard con mapa, filtros, indicadores y listado de expedientes operativos de la provincia de Málaga.
- O2. Aplicar filtros coherentes en las tres vistas y contar cada expediente una sola vez, excluyendo absorbidos.
- O3. Reutilizar la navegación al detalle para operadores, administradores, coordinadores y técnicos; estos últimos solo podrán consultar trabajos asignados a su usuario o a su equipo vigente.
- O4. Mantener el listado y los indicadores disponibles si falla únicamente la cartografía.
- O5. Actualizar datos al entrar, modificar filtros o solicitar refresco manual; usar componentes de interfaz simples compatibles con Expo, sin introducir una biblioteca gráfica adicional.

**No objetivos**

- N1. Sustituir Leaflet, el visor ciudadano o la política provincial vigente.
- N2. Implementar aquí geocodificación, asignaciones, microservicios de contexto/auditoría, aprendizaje automático o un almacén analítico independiente.
- N3. Actualización periódica automática, WebSockets o SSE; no se requieren para el diseño elegido.

**Dentro del alcance:** frontend, módulos `maps`, `incidents`, nueva lógica de analítica del monolito, contratos REST y pruebas de autorización y agregación.

**Fuera del alcance:** migración cartográfica, cambios de geometría/privacidad T01, incorporación de nuevos roles globales y desarrollo del flujo de trabajo técnico (dependencia).

## 4. Requisitos y drivers arquitectónicos

Los RF proceden del enunciado. Los requisitos de calidad, restricciones y prioridades son propuestas; los límites del mapa son los que ya establece su contrato.

| ID    | Tipo        | Necesidad / escenario                                                     | Criterio de aceptación y evidencia                                                                                             | Prioridad |
| ----- | ----------- | ------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ | --------- |
| RF02  | Funcional   | Ámbito por rol y pertenencia                                              | Pruebas positivas y negativas por usuario y departamento; ninguna fila o agregado no autorizado                                | Alta      |
| RF07  | Funcional   | Filtrado por estado, categoría, fecha, prioridad, departamento y distrito | Dataset conocido: coincidencia de IDs y totales con consulta de referencia; distrito condicionado a datos disponibles          | Alta      |
| RF08  | Funcional   | Mapa de expedientes y capas                                               | Marcadores/grupos y ficha coinciden con respuestas autorizadas; capas contextuales posteriores                                 | Alta      |
| RF15  | Funcional   | Indicadores por estado, categoría, territorio y resolución                | Recuentos exactos sobre fixtures; media solo con datos de resolución válidos                                                   | Alta      |
| RF17  | Funcional   | Análisis de zona y periodo                                                | Distribución territorial cuando exista asociación fiable; no inventar distrito                                                 | Media     |
| RQ-D1 | Calidad     | Carga con volúmenes representativos                                       | Medir p95/p99, errores, CPU y SQL con k6 y EXPLAIN; umbrales de dashboard pendientes de acordar tras línea base                | Alta      |
| RQ-D2 | Calidad     | Caída de proveedor de teselas                                             | En fallo inyectado de teselas, listado y estadísticas siguen consultables si API disponible; cero exposición adicional         | Alta      |
| RQ-D3 | Calidad     | Consulta espacial amplia                                                  | Mantener máximo vigente de 1000 elementos gráficos y timeout SQL de 5 s; 422/503 según contrato, nunca truncamiento silencioso | Alta      |
| RC-D1 | Restricción | Arquitectura y permisos existentes                                        | Sin nuevo contenedor para el dashboard; revisión de ADR-009/017, OpenAPI y C4                                                  | Alta      |

## 5. Arquitectura actual y dependencias

- **C4.** [Contexto](../diagrams/c4-context.mmd) y [contenedores](../diagrams/c4-containers.mmd).
- **Flujo actual:** cliente Expo → API REST Spring Boot → PostgreSQL; el cliente obtiene teselas OSM. `MapQueryService` y `MapIncidentRepository` proyectan y agrupan ubicaciones autorizadas en SQL. El mapa utiliza funciones nativas de PostgreSQL, no PostGIS; el catálogo `urban_context` sí utiliza PostGIS.
- **Dependencias:** `Incident`, `Report`, `DepartmentMembership`, catálogos, JWT y permisos actuales; F01 (trabajo técnico), F03 (distrito), F08 (analítica) en [pendientes](../pending.md). La aplicación aún no está desplegada en producción.

## 6. Alternativas consideradas

| Alternativa | Descripción                                                                  | Ventajas                                               | Inconvenientes / riesgos                                                                                      | Evidencia disponible                                             |
| ----------- | ---------------------------------------------------------------------------- | ------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| A           | Ampliar frontend existente y calcular estadísticas en Spring Boot/PostgreSQL | Reutiliza visor, permisos, contratos e infraestructura | Carga adicional SQL; requiere coordinar filtros                                                               | DD-004, MapScreen y contrato de analítica                        |
| B           | Portal BI independiente (Grafana/Metabase u otro)                            | Herramientas de gráficos maduras                       | Nueva infraestructura, integración de roles y riesgo de acceso excesivo; no cubre por sí solo flujo operativo | Comparación conceptual; sin prueba                               |
| C           | Microservicio de lectura/analítica con BD propia                             | Escalado independiente                                 | Replicación, consistencia eventual, operación y permisos duplicados                                           | Hipótesis para volúmenes futuros; sin medición que lo justifique |

**Criterios:** reutilización, privacidad, consistencia, coste operativo, latencia y evolución.

Elegimos A. Mantendremos Leaflet y OSM, con tarjetas y gráficos sencillos construidos a partir de componentes accesibles de React Native, como `View` y texto. No necesitamos Chart.js ni otra dependencia gráfica para esta primera versión; valoraremos una biblioteca multiplataforma si las visualizaciones resultan insuficientes.

## 7. Diseño propuesto

### 7.1. Visión y diagramas C4

- **L1:** mismos actores y sistema; explicitar el proveedor cartográfico externo si el C4 vigente no lo recoge. Técnico con acceso condicionado a asignaciones.
- **L2:** mismos contenedores, sin nueva base de datos. Actualizar relaciones del cliente con OSM y del frontend con analítica en la revisión del C4.
- **L3:** reutilizar `GeoMap`, separar filtros compartidos, indicadores y listado; módulo de analítica en el backend con política operativa común. El siguiente esquema muestra los componentes afectados por este diseño.

```mermaid
flowchart LR
  O[Operador / administrador / coordinador] --> F[Cliente Expo: dashboard]
  T[Técnico autorizado] --> F
  F -->|HTTPS teselas| OSM[OpenStreetMap externo]
  F -->|REST JWT| B[Spring Boot: monolito modular]
  subgraph B1[Componentes backend]
    M[Mapas existente]
    I[Incidencias existente]
    A[Analítica propuesta]
    P[Política de acceso operativo]
    M --> P
    I --> P
    A --> P
  end
  B -. incluye .-> B1
  P --> DB[(PostgreSQL)]
```

**Flujo y navegación:** si se aprueba la propuesta, adaptaremos el inicio del personal municipal en [Expo Router](../../frontend/src/app/index.tsx); mantendremos el inicio ciudadano, el visor `/map` y los enlaces existentes. El ámbito se determinará a partir de los permisos vigentes en el servidor; el booleano `staff` del cliente solo identifica roles globales y no es suficiente. Una cuenta con roles múltiples no pierde su condición ciudadana. Los datos se cargarán al entrar, cambiar los filtros o pulsar «Actualizar». No habrá sondeo periódico, SSE ni WebSockets. Un cambio de filtros reiniciará la paginación y actualizará el listado, mapa y agregados; mover únicamente el mapa no modificará los indicadores globales. La interfaz distinguirá el área visible del ámbito filtrado.

| Perfil                             | Ámbito del dashboard operativo                                                                                                                                                                              |
| ---------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| OPERATOR / ADMIN                   | Expedientes de ámbito global según la política existente.                                                                                                                                                   |
| DEPARTMENT_COORDINATOR             | Expedientes de los departamentos activos que coordina actualmente.                                                                                                                                          |
| TECHNICIAN                         | Solo trabajos con asignación activa al usuario o a un equipo al que pertenece de forma vigente. El backend comprueba la asignación vigente. No usar la mera pertenencia departamental para conceder acceso. |
| CITIZEN sin permisos municipales   | Mantiene el inicio ciudadano; no obtiene agregados operativos.                                                                                                                                              |
| AUDITOR sin otro permiso municipal | Acceso al dashboard de auditoría (DD-009), no al dashboard operativo.                                                                                                                                       |

**Composición de la vista:** la cabecera incluirá un botón de actualización y tarjetas con el total de incidencias, pendientes, activas, en curso, resueltas o cerradas y críticas activas. Se mostrarán distribuciones por estado y categoría, evolución temporal, filtros, mapa y listado. En escritorio, mapa y listado estarán juntos; en pantallas estrechas, uno debajo del otro. El área visible limitará únicamente el mapa, salvo que se acuerde un filtro explícito para las demás vistas. Los distritos y tiempos de resolución se incorporarán cuando existan datos fiables. Distinguiremos los estados de carga, ausencia de datos y error, e indicaremos la última actualización. El mapa ofrecerá etiquetas y leyenda, además del listado accesible, sin depender solo del color.

### 7.2. Interfaces y contratos

Prefijo vigente `/api/v1`. Fuentes: [mapas](../api/backend/paths/mapas.yaml), [incidencias](../api/backend/paths/incidencias.yaml), [analítica](../api/backend/paths/analitica.yaml), [StatisticsDTO](../api/backend/components/schemas/analitica.yaml).

| Operación GET             | Estado actual                                                                                                                    | Propuesta                                                                                        |
| ------------------------- | -------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| `/incidents`              | Implementada, OPERATOR/ADMIN; paginación, `status`, `categoryId`, `createdFrom`, `createdTo`, `priority`, `departmentId` y otros | Reutilizar sin romper contrato                                                                   |
| `/incidents/departmental` | Implementada, coordinación vigente                                                                                               | Reutilizar para coordinadores; no usar como sustituto del permiso técnico                        |
| `/map/incidents`          | Implementada, viewport (`minLat`, `minLon`, `maxLat`, `maxLon`, `zoom`), `status`, `categoryId`                                  | Añadir filtros comunes y ámbito operativo explícito sin cambiar por defecto el visor ciudadano   |
| `/incidents/{incidentId}` | Implementada con autorización propia                                                                                             | Reutilizar el acceso por asignación individual o de equipo                                       |
| `/analytics/statistics`   | `future`, OPERATOR/ADMIN, `from`, `to`, `districtId`                                                                             | Implementar y ampliar filtros y ámbito operativo; revisar DTO y unidades                         |
| Bandeja técnica           | Disponible en `GET /incidents/assigned-to-me`                                                                                    | Consumir el contrato de la bandeja y sus filtros de estado, departamento, prioridad y aceptación |

La API actual rechaza parámetros desconocidos; primero se ampliará su contrato y después se adaptará el cliente. Para estadísticas se propone mantener `from`/`to` de tipo fecha civil en Europe/Madrid y convertir internamente al intervalo UTC [inicio del día, inicio del día siguiente al final); alinear con fechas inclusivas de listados/mapa mediante traducción explícita de precisión y límites. Añadir `status`, `categoryId`, `priority`, `departmentId`; `districtId` solo cuando tenga soporte real. Propuesta de ámbito `scope=operational` en el mapa: no incluir visibilidad pública ajena; validar en backend. La API actual sigue funcionando sin ese parámetro. Revisar adaptación frontend a los estados del expediente.

Ejemplo de la respuesta propuesta de `StatisticsDTO`:

```json
{
  "from": "2026-11-01",
  "to": "2026-11-30",
  "totalIncidents": 12,
  "byStatus": [
    { "key": "PENDING", "label": "Pendiente", "count": 8 },
    { "key": "ASSIGNED_TO_DEPARTMENT", "label": "Derivada", "count": 4 }
  ],
  "byCategory": [{ "key": "uncategorized", "label": "Sin categoría", "count": 12 }],
  "byDistrict": [{ "key": "unknown", "label": "Sin distrito", "count": 12 }]
}
```

La categoría/distrito desconocidos son claves de agregación propuestas (no UUID). Omitir `averageResolutionHours` si no existe muestra válida y mostrar «Sin datos». Las consultas GET serán idempotentes, con `Cache-Control: no-store`. Se conservarán el formato de errores y los códigos previstos: 400 para validación, 401/403 para autenticación y permisos, 422 `MAP_RESULT_LIMIT`, 429 para cuotas y 503 para indisponibilidad o timeout. Un error no se representará como lista vacía. Se actualizará el contrato modular OpenAPI y se regenerará su versión consolidada.

### 7.3. Modelo y gestión de datos

La fuente de los indicadores será el conjunto de expedientes operativos (`Incident`) de la base principal, no los reportes, los grupos de marcadores ni los acontecimientos de auditoría. Se excluirán las incidencias absorbidas y se evitará multiplicar los recuentos por las relaciones con reportes, mediante `EXISTS` o una proyección única por UUID. La autorización se aplicará antes de calcular los agregados. Estados reales: `PENDING`, `ASSIGNED_TO_DEPARTMENT`, `WORK_ASSIGNED`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`; prioridad `LOW`, `MEDIUM`, `HIGH`, `CRITICAL` o null.

| Indicador propuesto        | Definición                                                                                                                                                         |
| -------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Total                      | Expedientes autorizados, no absorbidos, creados en periodo y que cumplen filtros                                                                                   |
| Pendientes                 | Estado operativo PENDING (no equivale a cantidad de reportes pendientes de revisión)                                                                               |
| Activas                    | PENDING, ASSIGNED_TO_DEPARTMENT, WORK_ASSIGNED o IN_PROGRESS                                                                                                       |
| En curso                   | IN_PROGRESS                                                                                                                                                        |
| Resueltos/cerrados         | RESOLVED o CLOSED, estado actual                                                                                                                                   |
| Críticas activas           | CRITICAL y no RESOLVED/CLOSED; HIGH puede mostrarse separadamente                                                                                                  |
| Evolución temporal         | Conteo de expedientes creados por periodo (día/semana), sin reconstruir estados pasados; extensión propuesta de StatisticsDTO                                      |
| Distribuciones             | Recuento por estado, categoría y distrito conocido/desconocido                                                                                                     |
| Tiempo medio de resolución | Media de horas entre creación y primera transición válida a RESOLVED de la cohorte filtrada; fuente disponible en incident_status_changes; indicar tamaño muestral |

En la primera versión no se persistirán indicadores precalculados. La evolución temporal refleja fechas de creación, no estados históricos. Como las respuestas pueden corresponder a instantes distintos, se mostrará la actualización y se permitirá refrescar la vista; no se garantiza una instantánea común entre peticiones. Los tiempos de resolución se calcularán a partir de los hechos operativos del dominio, no mediante una dependencia de auditoría. DD-005 ofrece distritos por REST. Queda por diseñar su uso en indicadores y la vigencia histórica de cada límite, sin leer directamente las tablas de contexto.

### 7.4. Fallos, concurrencia y resiliencia

Se conservarán las reglas de DD-004: cuadrícula pública de unos 100 m, agrupación hasta zoom 17, marcadores individuales desde 18, máximo de 1000 elementos gráficos, timeout SQL de 5 s y cuota local de 60 consultas por usuario con reposición de 60 por minuto. El ámbito operativo no cambiará el comportamiento del visor general. Ante un 422 se ofrecerá reducir el área o agrupar; ante un 429 se respetará `Retry-After`, y ante un 503 se mostrará el error con posibilidad de reintento manual. Se cancelarán o ignorarán las respuestas de filtros obsoletos y se aplicará debounce al movimiento del mapa. Un fallo de teselas no impedirá consultar el listado y los indicadores si la API sigue disponible. No se mostrarán ceros cuando falle la API ni se incorporará una caché distribuida o un circuit breaker sin evaluar su necesidad.

### 7.5. Seguridad

Reutilizar JWT, cuenta activa y correo verificado, con permisos vigentes consultados en backend. OPERATOR/ADMIN tienen ámbito global; DEPARTMENT_COORDINATOR solo departamento activo coordinado; TECHNICIAN solo accede a trabajos asignados activamente a sí mismo o a un equipo del que es miembro vigente. La vista propuesta deberá conservar este ámbito. Probar pérdida de acceso al finalizar o reasignar el trabajo o la pertenencia, y evitar que el mapa general público se mezcle con el ámbito operativo. No inferir acceso privado a partir de un marcador. No filtrar coordenadas privadas mediante consultas públicas; conservar privacidad, títulos genéricos y `canAccessPrivateDetail` del contrato. Sin datos personales en agregados ni logs. Comprobar revocación y pertenencias múltiples; los permisos del frontend son solo de presentación. El acceso al dashboard de auditoría se regirá por DD-009. `AUDITOR` por sí solo tampoco concede acceso operativo.

### 7.6. Operación y despliegue

Reutilizar cliente Expo/SPA Nginx y backend desplegado según [deployment](../deployment.md). El proveedor y la topología de despliegue todavía no están decididos. Respetar [política de teselas OSM](https://operations.osmfoundation.org/policies/tiles/) y atribución; no descarga masiva, revisar alternativa para carga real. SLI: latencia p95/p99, errores, tamaño de respuesta, consultas SQL, fallos de teselas y tiempo de carga. SLO nuevo pendiente de línea base y acuerdo. Medir con k6 y logs sin coordenadas ni PII. Escalar backend/BD tras medir, no introducir nuevas réplicas o cachés automáticamente. Reversión mediante bandera de ruta propuesta o despliegue de versión anterior, sin afectar API antigua.

## 8. Decisiones y trade-offs

| Decisión propuesta                | Beneficio                             | Coste / consecuencia          | ¿Requiere ADR?                                                   |
| --------------------------------- | ------------------------------------- | ----------------------------- | ---------------------------------------------------------------- |
| Reutilizar monolito y visor       | Menor complejidad                     | Carga SQL                     | Sí, extensión de arquitectura analítica si se aprueba            |
| Mantener Leaflet/OSM              | Sin migración                         | Dependencia teselas           | Referenciar ADR-017; nuevo ADR solo si cambia proveedor/política |
| Agregar por expediente autorizado | Coherencia y privacidad               | Consultas y pruebas de ámbito | Sí, si amplía autorización/contrato                              |
| Componentes de gráficos simples   | Multiplataforma sin dependencia nueva | Menos interactividad inicial  | No salvo cambio relevante                                        |

Los ADR-009 y ADR-017 recogen las decisiones vigentes sobre autorización y mapas. La ampliación del dashboard está pendiente de validación.

## 9. Plan de implementación y migración

1. Revisar alcance y semántica con responsables de expedientes, roles y contexto; fijar datos de prueba y criterios de carga.
2. Implementar estadísticas y filtros comunes; pruebas de contrato y SQL. Actualizar OpenAPI y pruebas de regresión del mapa público.
3. Sustituir el inicio municipal mediante vista integrada reutilizando GeoMap, listado y componentes Expo; preservar inicio ciudadano e incluir estados de error, refresco manual y accesibilidad.
4. Incorporar vista de coordinador y, con la bandeja vigente, técnico; probar denegación y cambios de asignación.
5. Desplegar incrementalmente y evaluar k6/uso de teselas; revertir interfaz y cambios aditivos si falla, conservar endpoints actuales.

**Dependencias:** F01/F03/F08, contrato de reportes de la PR #34, [DD-005](DD-005-contexto-urbano.md) para territorio, [DD-006](DD-006-duplicados.md) para selección de activos y política de acceso. Las consultas de estadísticas no dependen de DD-009. **Compatibilidad:** cambios aditivos, sin migración obligatoria prevista; cualquier índice/migración requerirá revisión Flyway y datos existentes.

## 10. Estrategia de verificación y evaluación

| Requisito  | Prueba/experimento                                              | Entorno y datos                                                      | Métrica / umbral                                                                 | Evidencia esperada      |
| ---------- | --------------------------------------------------------------- | -------------------------------------------------------------------- | -------------------------------------------------------------------------------- | ----------------------- |
| RF02       | JWT y permisos por rol/ámbito, revocación                       | Testcontainers, varios departamentos y titulares                     | 0 filas/contadores no autorizados                                                | Tests de integración    |
| RF07/RF15  | Filtros combinados, absorbidos y reportes múltiples             | Fixtures PostgreSQL                                                  | Conteos exactos; sin duplicados                                                  | Tests y respuestas JSON |
| RF08/RQ-D3 | Bordes, agrupación, privacidad, límites                         | `MapPostgresIT`, `MapPerformancePostgresIT` existentes y ampliados   | Contrato vigente 1000/5 s; errores explícitos                                    | CI y planes SQL         |
| RQ-D2      | Simular fallo de teselas y API separadamente                    | Cliente web/nativo con red interceptada                              | Listado/indicadores consultables si API sana; no falsos ceros                    | Evidencia UI            |
| O1/O5      | Inicio por rol, filtros y refresco manual, sin sondeo periódico | Expo web y pruebas funcionales nativas previstas                     | Inicio ciudadano intacto; datos se solicitan al entrar/cambiar filtros/refrescar | Capturas y tests UI     |
| RQ-D1      | Carga de mapa y estadísticas, comparar antes/después            | `k6/scenarios/map-read.js` y escenario nuevo; dataset representativo | p95/p99, tasa de errores, CPU/IO; SLO por negociar                               | Informe reproducible    |

El entorno local y CI permitirán comprobar contratos, permisos, SQL y fallos simulados. Las pruebas en cloud servirán para medir latencia, cuotas, comportamiento de teselas y costes en el entorno de despliegue. Las pruebas existentes se reutilizarán; todavía no se han ejecutado las pruebas de esta ampliación. Ver [desarrollo](../development.md) y [k6](../../k6/README.md).

## 11. Riesgos, hipótesis y cuestiones abiertas

| ID  | Tipo                | Descripción                                                        | Impacto                 | Acción y responsable propuesto                              |
| --- | ------------------- | ------------------------------------------------------------------ | ----------------------- | ----------------------------------------------------------- |
| H-1 | Hipótesis           | SQL actual soporta agregados sin servicio separado                 | Rendimiento             | Backend: medir línea base y carga                           |
| R-1 | Riesgo              | Conteos o mapa revelan expedientes de otro ámbito                  | Privacidad              | Backend/seguridad: pruebas de autorización antes de agregar |
| R-2 | Riesgo              | Dependencia y cuotas de teselas                                    | Disponibilidad          | Frontend/operación: atribución y alternativa                |
| Q-1 | Resuelta en backend | Asignación vigente y revocación                                    | Vista técnica pendiente | Reutilizar la autorización de la bandeja técnica            |
| Q-2 | Pregunta            | Distrito pendiente y primera resolución disponible en el historial | Indicadores parciales   | Backend/contexto: acordar procedencia y fórmula             |
| Q-3 | Pregunta            | SLO, volumen, periodo por defecto y granularidad temporal          | Evaluación              | Equipo: aprobar tras medición                               |

## 12. Revisión y resultado

- **Revisión:** Mario Fernández Calderón, pendiente de realizar.
- **Propuesta:** inicio municipal con ámbito provincial, acceso técnico limitado a trabajos autorizados, actualización por interacción y componentes Expo sencillos.
- **Resolución:** pendiente de validación por el cliente.
- **Decisiones registradas:** ADR-009 y ADR-017 como antecedentes; las ampliaciones relevantes se registrarán cuando se aprueben.

## Base de cálculo para el panel propuesto

El backend conserva la primera resolución en incident_status_changes. Se toma el mínimo changed_at de las transiciones a RESOLVED por expediente. El campo resolved_at representa la última resolución vigente y se limpia al reabrir. El cálculo utiliza el instante de negocio, con independencia de la recepción de eventos de auditoría. El panel y el ámbito operativo del mapa siguen en diseño.
