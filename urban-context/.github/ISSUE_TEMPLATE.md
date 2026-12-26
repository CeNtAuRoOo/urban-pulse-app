# DD-005: Microservicio de Contexto Urbano - Issues

El microservicio **`urban_context`** proporciona acceso REST y gRPC a datos urbanos normalizados, conjuntos de datasets (Malaga Open Data) y observaciones meteorológicas (AEMET), transformando geometrías desde EPSG:4326 → 25830.

## ✅ Estado actual del proyecto DD-005

| Componente | Implementado | Detalle |
|------------|--------------|---------|
| **Estructura Spring Boot** | ✅ | `pom.xml`, `application.properties`, estructura base en `src/main/java/es/grupo18/urbanpulse/urbancontext` |
| **Migraciones Flyway** | ✅ | `.flyway/v0__init_schema.sql` (PostGIS ext), `.flyway/v1__create_tables.sql` (3 tablas + indexes), `.flyway/v2__create_functions.sql` (SP geoespaciales) |
| **Models & Repositories** | ✅ | `Dataset.java`, `Feature.java`, `Location.java`, repos con queries espaciales PostGIS |
| **API REST** | 🟡 | `DatasetController.java` inicial; pendiente completar `FeatureController.java` + rutas para AEMET/observaciones |
| **gRPC Proto** | ✅ | `src/main/proto/urban/context/v1/urban_context.proto`: Feature, Dataset, Observation + servicios (GetFeature, SearchFeatures, ListDatasets, LookupAdminArea) |
| **Ingesta Python** | ✅ | `ingesta_urban_context.py` completa: descarga + pandas + shapely transform 4326→25830 + psycopg2 insertas; `requirements.txt`, `tests__init__.py` |
| **Tests de conexión** | ✅ | `conection_test.py`: validación DB, tablas urban_context.*, funciones urban_context.* |

## 📋 Requisitos DD-005 vs Implementación

| Objetivo DD-005 | Implementación | Estado |
|------------------|---------------|--------|
| O1. Microservicio independiente en BD propia | `urban_context_dev` PostgreSQL/PostGIS | ✅ Completado |
| O2. Ingesta periódica + tolerancia fallos | Scripts Python (`ingesta_urban_context.py`) | ✅ Implementado (mock URLs externas) |
| O3. API REST para frontend y backend | Spring Boot Web MVC | 🟡 Framework listo, controladores básicos |
| O4. BD independiente con PostGIS JSONB | `.flyway/v1__create_tables.sql` | ✅ Completo |
| O5. Consulta barrios/districts Málaga | `v2__create_functions.sql`: SP `get_admin_area_by_geom()` transformando 4326→25830 | ✅ Completo |

## 🔧 Configuración del proyecto DD-005

### Directorios creados

```
urban-context/
├── pom.xml                         # Maven (Spring Boot + PostGIS + gRPC)
├── application.properties          # DB postgresql://localhost:5432/urban_context_dev
│
├── .flyway/                        # Migraciones Flyway
│   ├── v0__init_schema.sql        # CREATE SCHEMA urban_context + POSTGIS ext
│   ├── v1__create_tables.sql      # datasets, features, observations (GEOMETRY 4326/25830)
│   └── v2__create_functions.sql   # get_admin_area_by_geom(), search_features_by_geom()
│
├── src/main/java/es/grupo18/urbanpulse/urbancontext/
│   ├── UrbanContextApplication.java
│   ├── config/BaseConfig.java     # @EnableTransactionManagement
│   ├── config/DataSourceConfig.java  # HikariDS + DS Bean
│   ├── model/Dataset.java         # datasetId, sourceType, dataValidityStart/end
│   ├── model/Feature.java         # GEOMETRY(POINT,4326), JSONB attributes
│   ├── model/Location.java        # lat/lon lists (EPSG:4326)
│   ├── repository/DatasetRepository.java
│   ├── repository/FeatureRepository.java  # queries espaciales PostGIS (ST_WITHIN, ST_DISTANCE, SP)
│   ├── service/DatasetService.java
│   └── service/FeatureService.java
│   └── api/DatasetController.java      # GET /api/v1/urban-context/datasets/{id}
│
├── src/main/proto/urban/context/v1/urban_context.proto  # gRPC messages + services
│
└── src/main/python/                       # Ingesta de datos externos (MALAGA_OPEN_DATA, AEMET)
    ├── ingesta_urban_context.py          # main pipeline: descarga → pandas → shapely 4326→25830 → psycopg2 inserts
    ├── requirements.txt                   # pandas>=2.1.0, psycopg2-binary, geoalchemy2, shapely
    ├── tests__init__.py                  # test_transform_geometry, test_validation_accept/reject, test_integration_pipeline
    ├── README.md                         # docu ingestía Python
    └── conection_test.py                 # test conexión DB + migraciones Flyway (tablas, funciones)
```

## 🚀 Cómo ejecutar DD-005

### 1. Verificar que las migraciones Flyway se hayan aplicado:

```bash
# Ejecutar tests de conexión
cd urban-context/src/main/python
python conection_test.py

# Expected output (si todo está bien):
=== INICIANDO TESTS DE CONEXIÓN URBANA_CONTEXT ===
Conectando a: localhost:5432/urban_context_dev...
✓ Conectado a DB urban_context_dev exitosamente
=== TEST DB CONNECTION PASADO ===
✓ TEST SCHEMA TABLAS PASADO (3 tablas encontradas)
✓ TEST FUNCIONES PASADO (1 funciones encontradas)
=== TODOS LOS TESTS DE CONEXIÓN COMPLETADOS ===
```

### 2. Ejecutar ingesta de datos urbanos (simulada):

```bash
python ingesta_urban_context.py --source MALAGA_OPEN_DATA
# Script validará campos requeridos, transformará geom 4326→25830, insertará features en urban_context.features
```

### 3. Ejecutar tests de unidad:

```bash
python tests__init__.py
# Test transform_geometry (shapely WGS84→Málaga UTM)
# Test validación accept (feature válido → insertado en BD mock)
# Test validación reject (missing fields → exception raised)
# Test integration pipeline completo
```

## 📝 Próximos pasos recomendados para finalizar DD-005

1. **Completar FeatureController.java**:
   - Añadir rutas REST expuestas en la tabla "Interfaces REST propuesta" de DD-005:
     ```java
     GET /api/v1/urban-context/features
     GET /api/v1/urban-context/features/{id}
     GET /api/v1/urban-context/features/byDatasetId(String datasetId)
     GET /api/v1/urban-context/neighborhoods  // lookup administrativas
     ```
   - Usar `FeatureService` con queries de repositorio espaciales (ST_WITHIN, SP).

2. **Integración de backend principal**:
   - Adaptar el backend Spring Boot a consultar datasets urbanos vía gRPC desde la API contextual.
   - Implementar contratos protobuf (`GetFeature`, `SearchFeaturesByGeomRequest`).

3. **Pruebas k6 del microservicio** (si aplica):
   - Verificar tiempos de respuesta para consultas geoespaciales en PostGIS con datos reales.
   - Simular fallos de descarga externa, validaciones parciales, tolerancia a fallas.

4. **Documentación final**:
   - Añadir OpenAPI/Swagger (`docs/api/urban-context/README.md`).
   - Actualizar diagramas C4 del proyecto (contenedor: `urban_context` independiente).
   - Incluir en CHANGELOG.md el commit DD-005 con descripción de cambios.

## 🔗 Referencias

- **DD-005**: [Design Document](../design-docs/DD-005-contexto-urbano.md)
- **Migraciones Flyway**: `.flyway/v[0-2]__*.sql`
- **Ingesta Python**: `src/main/python/ingesta_urban_context.py` + `tests__init__.py`
- **gRPC Proto**: `src/main/proto/urban/context/v1/urban_context.proto`
- **API REST**: `src/main/java/.../api/DatasetController.java` (pendiente FeatureController)
