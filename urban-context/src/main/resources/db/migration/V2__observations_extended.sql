-- DD-005 V2: Extended AEMET observation fields + composite index + AEMET dataset seed
--
-- Adds:
--   - wind_direction_degrees (0..360)
--   - precipitation_mm       (>= 0)
--   - pressure_hpa           (800..1200)
--   - composite index (feature_id, "timestamp" DESC) for "latest per station"
--   - AEMET dataset row required by the FK on observations.dataset_id
--
-- All idempotent (IF NOT EXISTS / ON CONFLICT).

ALTER TABLE urban_context.observations
    ADD COLUMN IF NOT EXISTS wind_direction_degrees DOUBLE PRECISION
        CHECK (wind_direction_degrees IS NULL
               OR (wind_direction_degrees >= 0 AND wind_direction_degrees <= 360)),
    ADD COLUMN IF NOT EXISTS precipitation_mm DOUBLE PRECISION
        CHECK (precipitation_mm IS NULL OR precipitation_mm >= 0),
    ADD COLUMN IF NOT EXISTS pressure_hpa DOUBLE PRECISION
        CHECK (pressure_hpa IS NULL OR (pressure_hpa >= 800 AND pressure_hpa <= 1200));

CREATE INDEX IF NOT EXISTS idx_observations_feature_timestamp
    ON urban_context.observations (feature_id, "timestamp" DESC);

-- Seed the AEMET dataset so on-demand fetch has a valid dataset_id to reference.
INSERT INTO urban_context.datasets
    (dataset_id, name, description, source_type, data_type, is_active, version)
VALUES
    ('aemet-observations',
     'AEMET Observaciones Convencionales',
     'Observaciones meteorológicas de estaciones AEMET (fetch on-demand)',
     'AEMET', 'JSON', true, 'v1')
ON CONFLICT (dataset_id) DO NOTHING;