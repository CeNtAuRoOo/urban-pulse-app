ALTER TABLE roles DROP CONSTRAINT roles_code_check;
ALTER TABLE roles ADD CONSTRAINT roles_code_check
    CHECK (code IN ('CITIZEN','OPERATOR','ADMIN','AUDITOR','DEPARTMENT_COORDINATOR','TECHNICIAN'));
INSERT INTO roles(code,description) VALUES ('AUDITOR','Consulta del registro general de auditoría');
ALTER TABLE user_roles DROP CONSTRAINT user_roles_global_only;
ALTER TABLE user_roles ADD CONSTRAINT user_roles_global_only CHECK (role_code IN ('CITIZEN','OPERATOR','ADMIN','AUDITOR'));
ALTER TABLE staff_invitations DROP CONSTRAINT staff_invitations_scope;
ALTER TABLE staff_invitations ADD CONSTRAINT staff_invitations_scope CHECK (
    (role_code IN ('OPERATOR','ADMIN','AUDITOR') AND department_id IS NULL) OR
    (role_code IN ('TECHNICIAN','DEPARTMENT_COORDINATOR') AND department_id IS NOT NULL));
