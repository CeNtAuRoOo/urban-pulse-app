-- DD-005: V1 - Urban context schema and tables
-- Idempotent: safe against the existing Neon schema
--   urban_context.contexto_urbano   (used by Feature.java)
--   urban_context.datasets          (used by Dataset.java)
--   urban_context.features          (legacy, untouched here; dropped in V3)
--   urban_context.observations      (new, for AEMET weather data)

CREATE SCHEMA IF NOT EXISTS urban_context;
CREATE EXTENSION IF NOT EXISTS postgis;

-- ============================================
-- datasets (Dataset.java)
-- ============================================
CREATE TABLE IF NOT EXISTS urban_context.datasets (
    id                    SERIAL PRIMARY KEY,
    dataset_id            VARCHAR(255) NOT NULL UNIQUE,
    name                  VARCHAR(255) NOT NULL,
    description           TEXT,
    source_type           VARCHAR(100) NOT NULL DEFAULT 'MALAGA_OPEN_DATA',
    data_type             VARCHAR(50)  NOT NULL DEFAULT 'JSON',
    is_active             BOOLEAN      NOT NULL DEFAULT TRUE,
    version               VARCHAR(16),
    data_validity_start   TIMESTAMP WITH TIME ZONE,
    data_validity_end     TIMESTAMP WITH TIME ZONE,
    created_at            TIMESTAMP WITH TIME ZONE DEFAULT NOW(),
    updated_at            TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

-- Neon's datasets is missing 3 nullable columns; add them idempotently.
ALTER TABLE urban_context.datasets ADD COLUMN IF NOT EXISTS description TEXT;
ALTER TABLE urban_context.datasets ADD COLUMN IF NOT EXISTS data_validity_start TIMESTAMP WITH TIME ZONE;
ALTER TABLE urban_context.datasets ADD COLUMN IF NOT EXISTS data_validity_end   TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_datasets_active
    ON urban_context.datasets (is_active);

-- ============================================
-- contexto_urbano (Feature.java)
-- ============================================
CREATE TABLE IF NOT EXISTS urban_context.contexto_urbano (
    id                BIGSERIAL PRIMARY KEY,
    feature_id        TEXT NOT NULL UNIQUE,
    source_table      TEXT NOT NULL,
    name              TEXT,
    type              TEXT,
    category          TEXT,
    description       TEXT,
    address           TEXT,
    phone             TEXT,
    email             TEXT,
    url               TEXT,
    geom              GEOMETRY(GEOMETRY, 25830),
    attributes        JSONB DEFAULT '{}'::jsonb,
    validation_status TEXT,
    updated_at        TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_contexto_urbano_geom
    ON urban_context.contexto_urbano USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_contexto_urbano_type
    ON urban_context.contexto_urbano (type);
CREATE INDEX IF NOT EXISTS idx_contexto_urbano_source
    ON urban_context.contexto_urbano (source_table);

-- ============================================
-- features (legacy, do not use from JPA)
-- ============================================
-- The legacy `features` table exists in Neon and lacks `is_active`.
-- We leave it untouched. If you want to clean it up, do so in a separate
-- migration (V3__drop_legacy_features.sql) once you confirm nothing uses it.
-- Do NOT create the `idx_features_active` index here: that is what broke
-- the previous run (column "is_active" does not exist).

-- ============================================
-- observations (AEMET weather data)
-- ============================================
CREATE TABLE IF NOT EXISTS urban_context.observations (
    id                    SERIAL PRIMARY KEY,
    feature_id            VARCHAR(255) NOT NULL,
    dataset_id            INTEGER REFERENCES urban_context.datasets(id),
    "timestamp"           TIMESTAMP WITH TIME ZONE NOT NULL,
    temperature_celsius   DOUBLE PRECISION
        CHECK (temperature_celsius >= -60 AND temperature_celsius <= 80),
    humidity_percent      DOUBLE PRECISION
        CHECK (humidity_percent >= 0 AND humidity_percent <= 100),
    wind_speed_kmh        DOUBLE PRECISION
        CHECK (wind_speed_kmh >= 0),
    created_at            TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_observations_timestamp
    ON urban_context.observations ("timestamp" DESC);
CREATE INDEX IF NOT EXISTS idx_observations_feature_id
    ON urban_context.observations (feature_id);
CREATE INDEX IF NOT EXISTS idx_observations_dataset_id
    ON urban_context.observations (dataset_id);