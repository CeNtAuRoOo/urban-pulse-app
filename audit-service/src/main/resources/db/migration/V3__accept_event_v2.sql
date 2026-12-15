-- V1 y V2 permanecen inmutables; no se modifica ningún acontecimiento existente.
ALTER TABLE audit_events DROP CONSTRAINT audit_events_schema_version_check;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_schema_version_check
    CHECK (schema_version IN (1, 2));
