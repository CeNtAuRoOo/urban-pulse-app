-- Nombre técnico del pool ordinario fijado por el bootstrap local/despliegue.
-- Este GRANT explícito no concede acceso a Flyway ni a futuras tablas.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname='audit_writer') THEN
        REVOKE ALL ON ALL TABLES IN SCHEMA public FROM audit_writer;
        GRANT SELECT, INSERT ON audit_events TO audit_writer;
        EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public REVOKE SELECT, INSERT ON TABLES FROM audit_writer', current_user);
    END IF;
END $$;
