package es.grupo18.urbanpulse.identity.model;

/**
 * Define los roles disponibles en UrbanPulse. Distingue entre roles globales, aplicables a toda la plataforma, y
 * departamentales, asociados a departamentos concretos.
 */
public enum RoleCode {

    /** Rol base para la comunicación y el seguimiento de reportes propios. */
    CITIZEN,
    /** Revisión y derivación municipal con ámbito global. */
    OPERATOR,
    /** Administración global y supervisión del trabajo municipal. */
    ADMIN,
    /** Consulta general de auditoría; no concede competencia municipal sobre expedientes. */
    AUDITOR,
    /** Coordinación durante un episodio vigente en el departamento responsable. */
    DEPARTMENT_COORDINATOR,
    /** Competencia departamental para ejecutar asignaciones individuales o de equipo. */
    TECHNICIAN;

    /**
     * Comprueba si el rol tiene ámbito global.
     *
     * @return true si el rol es global; false en caso contrario
     */
    public boolean isGlobal() {
        return switch (this) {
        case CITIZEN, OPERATOR, ADMIN, AUDITOR -> true;
        case DEPARTMENT_COORDINATOR, TECHNICIAN -> false;
        };
    }

    /**
     * Comprueba si el rol tiene ámbito departamental.
     *
     * @return true si el rol es departamental; false en caso contrario
     */
    public boolean isDepartmental() {
        return !isGlobal();
    }
}
