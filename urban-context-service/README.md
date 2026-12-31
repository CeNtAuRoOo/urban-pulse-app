# Contexto urbano

El catálogo espacial, las áreas administrativas y las observaciones convencionales se consultan en [REST](../docs/api/urban-context-service/openapi.json) bajo `/api/v1`. La API y la ingesta son procesos de la misma imagen. Comparten únicamente su PostgreSQL/PostGIS. [Decisión](../docs/adr/ADR-020-contexto-urbano-microservicio.md) · [Diseño](../docs/design-docs/DD-005-contexto-urbano.md) · [Secuencias](../docs/diagrams/README.md#clases-y-secuencias).

## Arranque local

Desde la raíz, en PowerShell 7 y Docker Linux, con los [puertos libres](../docs/development.md), ejecuta

```powershell
./scripts/run.ps1 -Mode integration -Action config -Seed -Web
./scripts/run.ps1 -Mode integration -Build -Seed -Web
./scripts/run.ps1 -Mode integration -Action status
Invoke-RestMethod http://localhost:8083/health/ready
./scripts/run.ps1 -Mode integration -Action ingest
./scripts/run.ps1 -Mode integration -Action stop
```

El perfil usa [configuración sintética](../scripts/env/urban-context-service.integration.env). Espera a que `context-migrate` y `db-seed` terminen correctamente y a que `context-ingest` publique 25 elementos de `demo` antes de abrir «Activos urbanos» en http://localhost:8888. La ejecución puntual usa la imagen de la pila en marcha. `-IntegrationProject up-context-xxxxxxxx` permite elegir un proyecto nuevo para todos los comandos de integración. Los puertos publicados siguen siendo los mismos.

En `dev` y `backend` copia [.env.example](.env.example) en `urban-context-service/.env.development` solo si falta y completa sus variables. Conserva cualquier fichero privado del prototipo fuera de la imagen. Traslada únicamente la clave de AEMET si procede y genera claves nuevas para identidad, cursores y base. No copies el secreto de firma del dominio. Añade `EXPO_PUBLIC_CONTEXT_API_URL=http://localhost:8083` al entorno local de Expo. El arranque de desarrollo conserva el volumen con nombre `context-data` de su propio proyecto. La renovación de los otros tres almacenes de desarrollo mantiene su comportamiento.

## Configuración y privilegios

Las variables siguientes usan el prefijo `CONTEXT_`. En Compose se interpolan por proceso. Fuera de Compose, prepara un `.env.production` privado por despliegue o las variables equivalentes del gestor de secretos e inyecta solo las que corresponden a cada proceso. Ningún comando local carga producción. No pases secretos como argumentos de compilación.

| Variables sin prefijo | Alcance y valores |
| --- | --- |
| `OWNER_PASSWORD`, `API_PASSWORD`, `INGEST_PASSWORD` | Entradas de Compose para tres roles distintos. El contenedor de PostgreSQL inicializa las cuentas en un volumen vacío. Para rotar en un volumen existente, cambiar también el rol en PostgreSQL |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `DB_SSLMODE` | Configuración efectiva de cada proceso. En local `context-db:5432/urban_context`, TLS desactivado solo en la red local. En producción usar el host del proveedor, CA de confianza y `verify-full` |
| `BACKEND_URL`, `SERVICE_KEY` | Origen interno del dominio sin ruta ni barra final. Local `http://backend:8080`. Usar HTTPS y red privada en destino. Clave exclusiva de 32 a 1024 caracteres ASCII visibles, igual en el dominio y la API. Compose la inyecta también en el backend |
| `CURSOR_SECRET`, `CORS_ORIGINS` | 32 bytes aleatorios en Base64 distintos de cualquier otra clave. Orígenes web exactos separados por coma sin espacios. Solo GET con Bearer. La rotación de clave invalida continuaciones |
| `SOURCES`, `FIXTURES` | Lista por coma de conjuntos autorizados. Vacía desactiva descargas. `FIXTURES=true` solo admite `demo` y no accede al portal |
| `INTERVAL_SECONDS`, `RETRY_SECONDS` | 86400 tras éxito, 900 tras fallo. Son intervalos por conjunto desde el fin de la ejecución |
| `AEMET_KEY`, `TTL_SECONDS` | Clave de OpenData solo para la API y TTL inicial de 1800 s. Sin clave, un refresco necesario usa el histórico o responde 503 |
| `CONNECT_TIMEOUT`, `READ_TIMEOUT`, `WEATHER_TIMEOUT`, `ATTEMPTS`, `COOLDOWN_SECONDS` | Para AEMET, 2 s de conexión, 3 de lectura, 8 en total, 3 intentos por paso y 60 s de circuito abierto |
| `LOG_LEVEL` | INFO por defecto. También DEBUG, WARNING o ERROR. No habilitar trazas de cabeceras ni registrar URL temporales |

El [Dockerfile](Dockerfile) fija Python 3.13 y usa `uv sync --locked`. Pydantic valida configuración y DTO. FastAPI, SQLAlchemy Core con Psycopg asíncrono y HTTPX reutilizan recursos por proceso. El pool admite ocho conexiones y dos adicionales con espera de tres segundos. Las consultas SQL tienen un límite de 30 s. La transformación se delega a PostGIS. `cryptography` proporciona AES-GCM para cursores. Las dependencias de desarrollo se quedan fuera del runtime.

El [lockfile](uv.lock) fija la resolución para las imágenes y para `uv run --locked`. Al cambiar una dependencia, revisa el árbol con `uv tree --locked` y los avisos con `uv audit --locked`. Conserva los avisos de licencia de las distribuciones al redistribuir la imagen. Entre las dependencias directas hay bibliotecas MIT y BSD, `cryptography` ofrece Apache 2.0 o BSD y `psycopg` y su distribución binaria usan LGPL 3.0. Las licencias de los datos se revisan por separado.

En una base nueva prepara los roles `context_api` y `context_ingest` y el propietario de migración. El [auxiliar de desarrollo](dev/roles.sh) solo crea roles. El propietario aplica `alembic upgrade head` y verifica `alembic current --check-heads`. Requiere PostGIS en `public` y permisos de esquema. Solo [Alembic](migrations/versions/) crea las tablas y asigna los privilegios. La API lee el catálogo y escribe únicamente observaciones y estado de estación. La ingesta modifica el catálogo y sus ejecuciones. La base no publica puerto en Compose. El proceso de API usa el comando predeterminado de la imagen. La tarea independiente ejecuta `python -m urban_context_service.ingestion schedule` o `once`.

## Registros y métricas

La API y el programador usan `python-json-logger` sobre `logging` y el cliente oficial `prometheus-client`, fijados en [uv.lock](uv.lock). `CONTEXT_LOG_LEVEL` regula el código propio. En Compose `INGEST_LOG_LEVEL` permite cambiar solo la ingesta. Uvicorn conserva el registro de acceso desactivado. La correlación asíncrona termina con la petición y no se reutiliza en el programador.

Prueba `./scripts/run.ps1 -Mode integration -Build -Seed -Observability` y `./scripts/run.ps1 -Mode integration -Action ingest -LogLevel DEBUG`. La consola de `once` identifica su turno y resultado. Consulta los procesos permanentes con `-Action logs -Service context-ingest` o `-Service urban-context-service`. Una ejecución repetida de `demo` comprueba 25 elementos sin crear otra versión.

`/metrics` de FastAPI queda fuera de OpenAPI. El programador abre su propio `/metrics` en 9091 interno cuando hay clave. La ejecución puntual no abre listener. En [Contexto](http://127.0.0.1:3000/d/up-context) compara la recencia de comprobación y publicación, los últimos turnos guardados y las decisiones de AEMET. El modo sintético no descarga datos de proveedores. Los dobles de prueba ejercitan el refresco y el histórico degradado. [Configuración de recogida](../docs/observability.md#puertos-credenciales-y-retención) · [Significado de cada serie](../docs/observability.md#contexto-y-publicación).

## Publicación municipal

El [manifiesto](src/urban_context_service/ingestion/sources.py) enumera recursos concretos de Málaga en GeoJSON EPSG:25830. Para activarlos en desarrollo usar `CONTEXT_SOURCES=barrios,distritos,hidrantes`, `CONTEXT_FIXTURES=false` y reconstruir la pila de desarrollo cuando proceda. Esto inicia descargas reales en el siguiente turno. Revisar antes la licencia y los campos públicos en las fichas del Ayuntamiento de Málaga para [barrios](https://datosabiertos.malaga.eu/dataset/sistema-de-informacion-cartografica-barrio/resource/4ec8b51b-3c4a-4e4a-a4c6-5f24eb2931ec), [distritos](https://datosabiertos.malaga.eu/dataset/sistema-de-informacion-cartografica-distrito-municipal/resource/61afe108-3337-4d68-99dc-5c03d44ca563) e [hidrantes](https://datosabiertos.malaga.eu/dataset/hidrantes/resource/7c37cb09-d394-474a-8e89-987aae97faa7). Las fichas identifican al Ayuntamiento de Málaga y la licencia CC BY 4.0. Conservar la atribución y comprobar los términos vigentes de reutilización. La selección se limita a estas capas con recurso, formato y CRS identificados. El prototipo de transporte de la EMT queda fuera hasta validar un recurso y un contrato de atributos que cumplan estos criterios.

1. Al arrancar y cada 30 s se comprueba en PostgreSQL si vence algún turno. La ejecución puntual omite el intervalo y respeta la exclusión. Un bloqueo transaccional breve, una restricción de ejecución única y el ID de turno impiden solapamientos al publicar. Tras cinco minutos se puede recuperar un turno interrumpido. SIGTERM deja terminar el conjunto actual. Salidas de la tarea puntual, 0 por éxito, 1 por fallo u ocupación y 2 por selección inválida.
2. `package_show` debe identificar el conjunto activo, la licencia y todos los recursos previstos. Se descarga solo del portal por HTTPS sin redirecciones, con 4 s de conexión, 15 de lectura, hasta tres intentos y 90 s por conjunto. Máximo 1 MiB de metadatos y 24 MiB por recurso. Se rechazan colecciones vacías, paginadas, con recuento contradictorio o con más de 50.000 elementos. Si el proveedor recorta un fichero válido sin señalarlo, la detección automática tiene límites. Revisar cambios bruscos de recuento antes de usarlo como inventario oficial.
3. Se aceptan puntos, líneas, multilíneas, polígonos y multipolígonos 2D. Las áreas solo admiten las dos últimas geometrías. Se valida el CRS y se transforma 4326 a 25830 cuando lo especifica el recurso. PostGIS comprueba topología, extensión regional y un máximo de 100.000 vértices por elemento. No se publican atributos crudos, personas ni contactos. El catálogo conserva nombre y categoría sujetos a depuración y deja la descripción sin informar hasta aprobar una fuente.
4. Cada clave de conjunto queda vinculada a un proveedor y un tipo. La identidad combina conjunto, recurso e identificador externo. Se prioriza el código del propio barrio o distrito y el número de hidrante frente a identificadores genéricos del fichero. Sin clave de origen se calcula SHA-256 de geometría, nombre y categoría. Una corrección de esos campos puede generar entonces una identidad nueva. Las colisiones abortan la publicación. Se calcula otra huella sobre el lote normalizado y ordenado. Una repetición actualiza la fecha de comprobación sin reemplazar la versión. Una versión distinta actualiza filas, reactiva identidades conocidas y marca las ausentes con `retired_at` en la misma transacción. La retirada oculta el detalle y las listas. Se conserva la última representación de cada identidad, sin archivo de todas sus geometrías anteriores.

## Tiempo observado

La [API de AEMET](https://opendata.aemet.es/dist/) se consulta solo para estaciones registradas, inicialmente [Málaga Aeropuerto, 6155A](https://www.aemet.es/es/eltiempo/observacion/ultimosdatos?k=and&l=6155A). El servicio solicita `/opendata/api/observacion/convencional/datos/estacion/{idema}` con `api_key` en cabecera, valida el envoltorio y recupera la [URL temporal](https://opendata.aemet.es/centrodedescargas/docs/FAQs220424.pdf) bajo `https://opendata.aemet.es/opendata/sh/` sin clave ni redirecciones. Interpreta el fichero en ISO-8859-15. `fint` sin zona corresponde a UTC. Se usan `ta` en °C, `hr` en %, `vv` en m/s, `dv` en grados, `prec` en mm y `pres` en hPa. Las magnitudes ausentes son nulas. Las series de otra estación, incoherentes, malformadas o sin ninguna medida válida no se insertan.

Solo la primera página por estación sin fechas comprueba el TTL y puede iniciar un refresco. La reserva caduca cinco segundos después del presupuesto. No mantiene la conexión durante HTTP. Una actualización concurrente espera con límite o usa los últimos datos. La inserción y la liberación de la reserva se confirman juntas. Se ignoran repeticiones de estación e instante. Una lista vacía válida renueva la sincronización sin borrar filas. Un error HTTP del proveedor, incluido un 404 sin serie verificable, no acredita que una estación local sea desconocida.

Se reintentan fallos transitorios de red, 408, 429 y 500/502/503/504 con espera exponencial desde 200 ms y hasta 100 ms aleatorios. Si `Retry-After` supera dos segundos se aplaza la siguiente oportunidad de refresco. Tras un fallo hay una pausa mínima de dos segundos y tras tres se abre el circuito por estación. Solo un solicitante prueba la recuperación. Una sincronización válida lo cierra. `observedAt`, `downloadedAt` y `syncedAt` distinguen medida, primera descarga y última sincronización. `stale` usa el instante más antiguo entre medida y sincronización. `fallback` señala que falló el refresco. Sin datos válidos ante fallo, la lectura que necesitaba refresco devuelve 503.

## Transición del catálogo

Se realizó la extracción antes del primer despliegue. No hay inventario de producción que importar. La [V1 municipal](../backend/src/main/resources/db/migration/V1__initial_schema.sql) deja de crear `cartografia.contexto_urbano`, sus índices y el propio esquema. Conserva PostGIS y los índices de proximidad para detectar duplicados. Alembic crea el único catálogo en `urban_context.features`.

1. Instalar el dominio en una base vacía. La V1 cambia de checksum. Los modos `dev` y `backend` renuevan la base municipal desechable y el modo `integration` usa el proyecto `urban-pulse-integration-context`. Si ya hay volúmenes del proyecto anterior, dejarlos separados. No ejecutar `flyway repair` para ocultar el cambio.
2. Aplicar `alembic upgrade head` en la base independiente de contexto. Una instalación del prototipo con su propio historial Flyway requiere otra base. No marcarla como migrada ni asignar la revisión a mano. Comprobar `alembic current --check-heads` y la disponibilidad de la API.
3. Publicar los conjuntos seleccionados y comprobar origen, recuento, WKT, distancias y acceso desde Expo. Los identificadores numéricos son locales a la nueva base. Descartar los cursores anteriores.

Cuando existan instalaciones con datos que deban conservarse, los cambios posteriores se harán mediante migraciones incrementales según [ADR-006](../docs/adr/ADR-006-flyway.md).

## Pruebas y diagnóstico

La distribución de fuentes y el wheel incluyen la [licencia del código propio](LICENSE). La distribución de fuentes incluye el código, las migraciones, las pruebas y los archivos de construcción indicados en [pyproject.toml](pyproject.toml). Hatchling excluye los archivos `.env*` incluso al empaquetar fuera del repositorio. La etapa de pruebas monta un `.env.production` sintético y [comprueba el contenido del archivo de fuentes y del wheel](tests/check_distribution.py).

`./scripts/test.ps1 -Target context -Docker` construye el paquete, comprueba Ruff, ejecuta pytest contra PostGIS desechable y coteja FastAPI con el JSON publicado. `-Unit` excluye PostGIS y `-Integration` selecciona sus casos. `./scripts/openapi.ps1 -Context -Validate` compara también el esquema desde el host con uv y Python 3.13. [Operación](../docs/operations.md#contexto-urbano) · [Cobertura y límites](../docs/testing.md#contexto-urbano).
