# DD-004 — Privacidad del mapa provincial y consulta de activos

El visor ordinario, sin parámetro `scope`, lee cuenta, ámbito y posiciones en REPEATABLE READ. El personal global ve la posición operativa exacta. También la ven la coordinación vigente de su departamento activo, el técnico elegible de la asignación actual y el informante de al menos un reporte validado del expediente. Para los demás, la presencia de algún reporte validado habilita la posición aproximada. Los expedientes absorbidos se excluyen antes del agrupamiento. Los predicados EXISTS conservan una sola posición por expediente y la precisión de ese punto no confiere acceso al detalle. El indicador canAccessPrivateDetail se activa por permiso global, coordinación vigente o trabajo elegible. El predicado de trabajo se aplica también al excluir las posiciones exactas del conjunto aproximado antes de agrupar.

## Procedencia del contorno provincial

La geometría fija de las funciones SQL de V1 deriva de Unidades Administrativas del Instituto Geográfico Nacional (IGN/CNIG).

- Recurso: <https://api-features.ign.es/collections/administrativeunit/items/1174486?f=json>.
- Colección: <https://api-features.ign.es/collections/administrativeunit?f=json>.
- Fecha de descarga/versionado: **2026-11-10**. El servicio no aporta fecha de edición
  del elemento; no se confunde la fecha de descarga con una fecha de levantamiento.
- `nationalcode=34012900000`, `nationallevelname=Provincia`, nombre Málaga.
  No es el municipio homónimo (`34012929067`).
- CRS de descarga: OGC CRS84, WGS84, orden **longitud, latitud** en grados.
- Geometría: MultiPolygon, un polígono, un anillo exterior, 12.339 vértices contando
  el de cierre; ningún hueco en esta versión. No se han eliminado islas ni huecos.
- SHA-256: `eb15c7b0de3b648bedc52202a79af47c8887841dce2914986cfca774d8d101ba`.
- Licencia [CC-BY 4.0 del IGN](https://www.ign.es/resources/licencia/Condiciones_licenciaUso_IGN.pdf).
  Atribución: **Unidades Administrativas, descarga 2026-11-10, CC-BY 4.0 ign.es**.
  El recurso SQL proyectado es una obra derivada de este conjunto.

El futuro visor debe incluir la atribución del contorno cuando lo represente. Su precisión
es la de la fuente; no sustituye un deslinde legal ni una línea de costa en tiempo real.
Se incluyen puntos sobre la línea oficial. No se aplica buffer administrativo que
admita ubicaciones de provincias vecinas o mar abierto.

La proyección métrica local es cilíndrica equidistante esférica (no EPSG:3857):

```text
R = 6371008.8 m; origen = (lon -4.5°, lat 36.75°); paralelo estándar = 36.75°
x = R * radians(lon + 4.5) * cos(radians(36.75))
y = R * radians(lat - 36.75)
```

Es afín respecto a las coordenadas del contorno, por lo que conserva la inclusión
en sus segmentos. Distorsión métrica pequeña en esta provincia, adecuada para
**unos** 100 m (no mediciones topográficas ni distancias exactas). La entrada y
salida del API sigue siendo WGS84. Las funciones SQL implementan la inversa.

En el intervalo de latitudes del recurso (36.310280594–37.282199489°), un lado
proyectado de 100 m corresponde aproximadamente a 99.54–100.80 m este/oeste y
99.79–99.81 m norte/sur, usando radios locales del elipsoide WGS84. Así se evita
interpretar un número arbitrario de decimales geográficos como metros.

## Posición pública y ejecución de la consulta

Se usa la proyección cilíndrica equidistante local definida en el recurso y una
cuadrícula fija de 100 m. El punto público es su centro. Si el centro queda fuera
del contorno (costa/frontera), se proyecta **el centro**, no el punto privado, al
segmento oficial más próximo, con desempate por orden del anillo. Toda ubicación
de una misma celda obtiene el mismo punto público; no depende del UUID, usuario,
viewport, estado, categoría o zoom. Así no existe un oráculo de posición privada
mediante rectángulos diminutos. La pertenencia a la provincia sigue siendo una
condición administrativa sobre la ubicación original.

La ubicación operativa de `incidents` permanece fija desde el alta. Las correcciones de coordenadas afectan únicamente al reporte. La rama pública filtra por el punto aproximado
y solo transporta esa ubicación a la proyección JDBC. Los grupos se
construyen después de ese filtrado. No se registran coordenadas ni cuerpos en logs.

No es anonimización: la celda, el historial, el contexto y las zonas costeras pueden
reducir considerablemente el área plausible. Tampoco se garantiza una distancia
mínima de 100 m entre punto original y público: 100 m es el lado de la celda. Los
marcadores públicos pueden coincidir y no deben desplazarse usando datos privados.

### Reutilización del punto público por celda (2026-11-15)

La consulta materializa candidatos autorizados y filtrados por estado/categoría,
selecciona un representante por celda de privacidad de 100 m y materializa su punto
público. Evalúa `map_public_point_v1` una sola vez por celda candidata y reutiliza
el resultado para todas sus incidencias. La función permanece intacta; no se añaden tablas persistentes ni cachés entre peticiones. La rama exacta aplica el ámbito global, la coordinación vigente, el trabajo técnico elegible o la titularidad de un reporte validado.

Para acotar candidatos se usa el índice GiST de ubicación exacta con el bbox
ampliado 150 m por eje en la proyección local. Es una preselección conservadora:
original a centro de celda <= 50√2 m; si el centro está fuera, la frontera más
próxima no está más lejos que el original interior. El desplazamiento completo
es <= 100√2 m (141,43 m), con margen para tolerancias numéricas. La inclusión
definitiva se decide **siempre por el punto público y el bbox solicitado**, antes
de agrupar y contar. La preselección no excluye posiciones públicas visibles aunque
su original esté fuera del viewport. Los CTE `MATERIALIZED` evitan reevaluaciones
por incidencia. V1 solo indexa el punto exacto tras contrastar el predicado y el coste.

## Agrupación y costes

La cuadrícula de grupos está anclada al mismo origen y tiene lado
`100 * 2^(17-zoom)` m para zoom 0..17. Son celdas anidadas. Desde zoom 18 se devuelve
un marcador por UUID, incluso si varias posiciones son idénticas. Un singleton de
cualquier zoom se representa como INCIDENT; el resto como CLUSTER. El identificador
`g1:zoom:columna:fila` es determinista. Conteo y pertenencia corresponden únicamente
al viewport/filtros/usuario actual, por lo que pueden cambiar al desplazar el mapa.
La posición es la del miembro con menor UUID lexicográfico; permanece dentro de
provincia y viewport y nunca promedia posiciones ocultas.

SQL aplica visibilidad, filtro espacial, estado y categoría antes de agrupar. Con
`scope=operational`, el [panel municipal](DD-007-dashboard-municipal.md) limita los
candidatos a incidencias con acceso privado vigente. Ser informante o poder ver una
posición pública no basta. En este ámbito puede restringir también por prioridad,
departamento y periodo de alta. Ambos modos comparten el límite de 1.001 filas de
proyección (1.000 resultados y un centinela).
La fila centinela produce 422 MAP_RESULT_LIMIT y no una respuesta truncada. `count`
es el número de gráficos y `totalIncidents` la suma de sus incidencias. El trabajo
interno de PostgreSQL sí depende del volumen visible: tiene timeout 5 s y puede usar
temporales para agregar. Cuota en memoria de 60 consultas por usuario y reposición
60/minuto, compartiendo el limitador acotado existente. No es una cuota distribuida.

El viewport debe tener amplitud por eje <= `min(360,1440/2^zoom)` grados. Se permiten
vistas amplias a zoom bajo, incluso el mundo, pero solo se consideran incidencias
provinciales. La cuadrícula y los límites evitan una respuesta individual ilimitada.

La fase [`map_query`](../observability.md#fases-internas) mide la consulta de candidatos visibles antes de construir la respuesta. El histograma HTTP cubre el tiempo completo del servidor. Compara ambos con el escenario `map` de k6 sin incorporar coordenadas, polígonos, títulos ni filtros del lector a las etiquetas.

## PostgreSQL nativo en Mapas (independiente de PostGIS)

Los tipos nativos point, polygon, lseg y box permiten contención y proyección a la
frontera. El GiST sobre la posición exacta sirve a ambas ramas con sus respectivos rectángulos.
**Este módulo `maps` no depende de PostGIS ni de JTS**: sus funciones e índices se
implementan con PostgreSQL nativo.

La V1 municipal utiliza PostGIS para las búsquedas de duplicados sobre reportes e
incidencias. El catálogo espacial tiene su propia base con PostGIS. El endpoint
`/map/incidents` utiliza tipos y funciones nativas de PostgreSQL. Su GiST parcial
solo incluye ubicaciones dentro de Málaga. Los índices de reportes permiten comprobar si el expediente tiene algún miembro validado y si pertenece al solicitante. Las funciones son IMMUTABLE y versionadas porque su contorno
y proyección son constantes. No acceden a tablas externas ni redes.
Las funciones compuestas fijan el search_path del esquema de instalación; funcionan
también al construir índices sobre datos existentes, cuando PostgreSQL restringe
el search_path del proceso, y cuando se instalan en un esquema distinto de public.

El contorno tiene 12.339 vértices. La aproximación de celdas costeras cuesta más que filtrar por rectángulo. La validación y la consulta comparten un plazo transaccional de 5 s. Un timeout devuelve 503 y nunca se interpreta como mapa vacío.

### Comprobación del índice espacial

`MapExperiment` compara el SQL de `MapIncidentRepository` y su respuesta con y sin `maps_public_location_idx` en una base desechable. Para repetir desde la raíz con Docker en ejecución puede usarse el siguiente comando. Los planes y las muestras quedan en `backend/target/map-experiment/`.

```sh
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it -Dtest=MapExperimentTest -Dit.test=MapPerformancePostgresIT -Durbanpulse.map.samples=100
```

En dos series locales con orden inverso, cinco calentamientos y cien muestras por combinación se contrastaron costa y mezcla de ubicaciones, entre 1.000 y 50.000 expedientes, con acceso público y global. Las respuestas fueron iguales. Los planes emplearon `maps_exact_location_idx` y se observaron cero lecturas del índice retirado. Con 50.000 expedientes, la segunda serie leyó 477.153 bloques en la consulta pública y 1.039 en la exacta en ambas variantes. Actualizar cien ubicaciones pasó de 2.882 bloques con el índice a 2.703 sin él. Los percentiles de cola y el coste de insertar variaron según el orden. La retirada evita mantener una expresión sin consumidor acreditado. Estos datos no establecen una mejora universal de latencia.

Si una consulta futura filtra por la expresión del punto público, contrastar antes su plan y el coste de escritura. Para recuperar el índice se utilizaría otra migración con la definición original, sin alterar V1.

```sql
CREATE INDEX maps_public_location_idx ON incidents USING gist (map_public_point_v1(latitude, longitude))
  WHERE map_in_malaga_v1(latitude, longitude);
```

## Catálogo espacial

El [servicio de contexto](../../urban-context-service/README.md) gestiona el catálogo y su detalle. La clave primaria es un BIGINT de identidad limitado a enteros seguros para el cliente. La tabla exige origen, geometría válida, finita y bidimensional en SRID 25830. Admite puntos, líneas y polígonos. Un índice GiST cubre la geometría y otro índice ordena por origen e identidad. El SQL espacial califica la tabla con su esquema. Las siete funciones de Mapas y sus índices siguen usando tipos nativos de PostgreSQL.

La búsqueda transforma el centro WGS84 a EPSG:25830, aplica `ST_DWithin` en metros y ordena por distancia e ID. Selecciona hasta 500 coincidencias y una fila de control para `hasMore`. Rechaza con 400 un punto no proyectable identificado por PostGIS. El catálogo sin centro recorre los ID ascendentes por cursor. Ambos modos combinan `type` y `category`. Devuelven identidad, origen, nombre, categoría, descripción y geometría WKT. Las claves de contacto tienen valor nulo. [Modos y límites](../api/README.md#activos-urbanos).

## Verificación y evolución

MapPostgresIT y MapPerformancePostgresIT ejercitan fronteras, filtros, visibilidad, centinela y evaluación por celda. La cobertura histórica de UrbanAssetControllerIT se traslada a [pytest con PostGIS](../../urban-context-service/tests/test_ingestion.py). La autorización se prueba también en el dominio. [ADR-017](../adr/ADR-017-mapas-provinciales-privacidad.md) · [ADR-018](../adr/ADR-018-catalogo-espacial.md) · [Contrato](../api/README.md) · [Decisiones abiertas](../pending.md#territorio).
