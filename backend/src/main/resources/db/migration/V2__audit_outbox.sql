CREATE TABLE audit_outbox (
    id uuid PRIMARY KEY CHECK (uuid_extract_version(id) = 7),
    schema_version integer NOT NULL CHECK (schema_version = 2),
    payload text NOT NULL CHECK (octet_length(payload) <= 32768 AND jsonb_typeof(payload::jsonb) = 'object'),
    occurred_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','IN_FLIGHT','PUBLISHED')),
    attempts bigint NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    failure_code varchar(32) CHECK (failure_code IN ('NACK','UNROUTABLE','UNCERTAIN','TRANSPORT','INTERRUPTED')),
    lease_token uuid,
    lease_until timestamptz,
    CHECK ((state = 'PUBLISHED') = (published_at IS NOT NULL)),
    CHECK ((state = 'IN_FLIGHT') = (lease_token IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE INDEX audit_outbox_pending_idx ON audit_outbox(next_attempt_at, recorded_at, id) WHERE state <> 'PUBLISHED';
CREATE FUNCTION protect_audit_outbox_payload() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.id,NEW.schema_version,NEW.payload,NEW.occurred_at,NEW.recorded_at)
       IS DISTINCT FROM (OLD.id,OLD.schema_version,OLD.payload,OLD.occurred_at,OLD.recorded_at) THEN
        RAISE EXCEPTION 'Immutable audit outbox payload' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER audit_outbox_immutable BEFORE UPDATE ON audit_outbox
    FOR EACH ROW EXECUTE FUNCTION protect_audit_outbox_payload();
