CREATE TABLE audit_events (
    id uuid PRIMARY KEY CHECK (uuid_extract_version(id) = 7),
    schema_version integer NOT NULL CHECK (schema_version = 1),
    source varchar(80) NOT NULL,
    action varchar(80) NOT NULL,
    resource_type varchar(80) NOT NULL,
    resource_id varchar(128) NOT NULL,
    actor_user_id uuid,
    report_id uuid,
    incident_id uuid,
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    request_id varchar(128),
    summary varchar(500),
    details jsonb NOT NULL CHECK (jsonb_typeof(details) = 'object')
);

CREATE INDEX audit_time_idx ON audit_events (occurred_at, id);
CREATE INDEX audit_actor_idx ON audit_events (actor_user_id, occurred_at, id) WHERE actor_user_id IS NOT NULL;
CREATE INDEX audit_action_idx ON audit_events (action, occurred_at, id);
CREATE INDEX audit_resource_idx ON audit_events (resource_type, resource_id, occurred_at, id);
CREATE INDEX audit_report_idx ON audit_events (report_id, occurred_at, id) WHERE report_id IS NOT NULL;
CREATE INDEX audit_incident_idx ON audit_events (incident_id, occurred_at, id) WHERE incident_id IS NOT NULL;
CREATE INDEX audit_origin_idx ON audit_events ((details->>'originIncidentId'), occurred_at, id)
    WHERE action = 'REPORT_REASSOCIATED';

-- Defensa adicional a los GRANT del usuario de ejecución. El administrador/migrador
-- sigue siendo una autoridad de confianza capaz de alterar el esquema.
CREATE FUNCTION refuse_audit_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_events is append-only' USING ERRCODE = '42501';
END;
$$;
CREATE TRIGGER audit_no_mutation BEFORE UPDATE OR DELETE OR TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_audit_mutation();
