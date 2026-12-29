"""Catálogo único en una base nueva. Falla si hay un esquema heredado."""

from alembic import op

revision = "0001"
down_revision = None


def upgrade():
    op.execute("CREATE EXTENSION IF NOT EXISTS postgis WITH SCHEMA public")
    op.execute("CREATE SCHEMA urban_context")
    op.execute("""
        CREATE TABLE urban_context.datasets (
            id varchar(64) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9_-]*$'),
            provider text NOT NULL,
            kind text NOT NULL CHECK (kind IN ('asset','neighborhood','district')),
            license text NOT NULL CHECK (license <> ''),
            version text NOT NULL,
            published_at timestamptz NOT NULL,
            checked_at timestamptz NOT NULL,
            item_count integer NOT NULL CHECK (item_count > 0)
        )
    """)
    op.execute("""
        CREATE TABLE urban_context.features (
            id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY CHECK (id BETWEEN 1 AND 9007199254740991),
            dataset_id varchar(64) NOT NULL REFERENCES urban_context.datasets(id),
            resource text NOT NULL CHECK (resource <> ''),
            external_id text NOT NULL CHECK (length(external_id) BETWEEN 1 AND 256),
            source_srid integer NOT NULL CHECK (source_srid IN (25830,4326)),
            name varchar(200), category varchar(100), description varchar(500),
            geom public.geometry(Geometry,25830) NOT NULL,
            version text NOT NULL,
            valid_from timestamptz NOT NULL,
            retired_at timestamptz,
            UNIQUE (dataset_id, resource, external_id),
            CHECK (public.ST_IsValid(geom) AND NOT public.ST_IsEmpty(geom)
              AND public.ST_NDims(geom)=2 AND public.ST_NPoints(geom) BETWEEN 1 AND 100000
              AND public.GeometryType(geom) IN ('POINT','LINESTRING','MULTILINESTRING','POLYGON','MULTIPOLYGON')
              AND public.ST_CoveredBy(geom,public.ST_MakeEnvelope(250000,3900000,500000,4250000,25830)))
        )
    """)
    op.execute(
        "CREATE INDEX features_geom ON urban_context.features USING gist(geom) WHERE retired_at IS NULL"
    )
    op.execute(
        "CREATE INDEX features_source ON urban_context.features(dataset_id,id) WHERE retired_at IS NULL"
    )
    op.execute("""
        CREATE TABLE urban_context.ingestion_runs (
            id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            dataset_id varchar(64) NOT NULL,
            started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
            finished_at timestamptz,
            result text NOT NULL CHECK (result IN ('running','ok','failed','interrupted')),
            version text, item_count integer, retired_count integer, error_code text,
            CHECK ((finished_at IS NULL) = (result='running'))
        )
    """)
    op.execute(
        "CREATE UNIQUE INDEX one_run ON urban_context.ingestion_runs(dataset_id) WHERE result='running'"
    )
    op.execute("CREATE INDEX runs_latest ON urban_context.ingestion_runs(dataset_id,id DESC)")
    op.execute("""
        CREATE TABLE urban_context.stations (
            id varchar(8) PRIMARY KEY CHECK (id ~ '^[A-Z0-9]{3,8}$'),
            name text NOT NULL,
            synced_at timestamptz,
            lease uuid, retry_at timestamptz,
            failures integer NOT NULL DEFAULT 0 CHECK (failures>=0)
        )
    """)
    op.execute("INSERT INTO urban_context.stations(id,name) VALUES ('6155A','Málaga Aeropuerto')")
    op.execute("""
        CREATE TABLE urban_context.observations (
            station_id varchar(8) REFERENCES urban_context.stations(id),
            observed_at timestamptz NOT NULL,
            downloaded_at timestamptz NOT NULL,
            temperature double precision CHECK (temperature BETWEEN -100 AND 70),
            humidity double precision CHECK (humidity BETWEEN 0 AND 100),
            wind double precision CHECK (wind BETWEEN 0 AND 150),
            direction double precision CHECK (direction BETWEEN 0 AND 360),
            precipitation double precision CHECK (precipitation BETWEEN 0 AND 1000),
            pressure double precision CHECK (pressure BETWEEN 300 AND 1100),
            CHECK (num_nonnulls(temperature,humidity,wind,direction,precipitation,pressure)>0),
            PRIMARY KEY (station_id,observed_at)
        )
    """)
    op.execute(
        "CREATE INDEX observations_time ON urban_context.observations(observed_at DESC,station_id DESC)"
    )
    op.execute("GRANT USAGE ON SCHEMA urban_context TO context_api, context_ingest")
    op.execute("GRANT SELECT ON urban_context.datasets,urban_context.features TO context_api")
    op.execute("GRANT SELECT, INSERT ON urban_context.observations TO context_api")
    op.execute(
        "GRANT SELECT, UPDATE(synced_at,lease,retry_at,failures) ON urban_context.stations TO context_api"
    )
    op.execute(
        "GRANT SELECT, INSERT, UPDATE ON urban_context.datasets,urban_context.features,urban_context.ingestion_runs TO context_ingest"
    )
    op.execute("GRANT USAGE ON ALL SEQUENCES IN SCHEMA urban_context TO context_ingest")


def downgrade():
    raise NotImplementedError("Restaurar una copia verificada en una base distinta")
