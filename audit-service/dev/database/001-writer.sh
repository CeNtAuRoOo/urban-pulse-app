#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  --set=writer_password="$AUDIT_WRITER_PASSWORD" <<'SQL'
CREATE ROLE audit_writer LOGIN PASSWORD :'writer_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE audit TO audit_writer;
GRANT USAGE ON SCHEMA public TO audit_writer;
-- Flyway V2 concede solo SELECT e INSERT sobre audit_events.
SQL
