-- DD-005: Inicialización del schema urban_context
CREATE SCHEMA IF NOT EXISTS urban_context;

-- PostGIS: instalado en el schema public (por defecto). Las funciones ST_*
-- son globales, no hace falta ponerlas en urban_context.
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS postgis_topology;

-- Permisos mínimos
GRANT USAGE ON SCHEMA urban_context TO PUBLIC;