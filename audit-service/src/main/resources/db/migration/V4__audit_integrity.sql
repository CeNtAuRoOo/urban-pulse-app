-- Las variantes ajenas a RFC 9562 devuelven NULL. Validar también las filas previas.
ALTER TABLE audit_events ADD CONSTRAINT audit_events_uuidv7
    CHECK ((uuid_extract_version(id) = 7) IS TRUE) NOT VALID;
ALTER TABLE audit_events VALIDATE CONSTRAINT audit_events_uuidv7;
ALTER TABLE audit_events DROP CONSTRAINT audit_events_id_check;
