#!/bin/sh
set -eu
psql --set ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv api CONTEXT_API_PASSWORD
\getenv ingest CONTEXT_INGEST_PASSWORD
CREATE ROLE context_api LOGIN PASSWORD :'api';
CREATE ROLE context_ingest LOGIN PASSWORD :'ingest';
SQL
