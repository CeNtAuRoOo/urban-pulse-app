-- No migrar ni descartar en silencio históricos de una instalación existente.
-- Para bases con datos, exportar y verificar la copia antes de autorizar el corte en la sesión Flyway.
LOCK TABLE audit_events IN ACCESS EXCLUSIVE MODE;
DO $cut$
BEGIN
    IF EXISTS (SELECT FROM audit_events)
       AND current_setting('urbanpulse.legacy_audit_archived', true) IS DISTINCT FROM 'yes' THEN
        RAISE EXCEPTION 'Archivar audit_events y confirmar urbanpulse.legacy_audit_archived=yes en Flyway antes del corte';
    END IF;
END
$cut$;
DROP TABLE audit_events;
