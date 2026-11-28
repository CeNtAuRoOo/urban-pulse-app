package es.grupo18.urbanpulse.incidents.model;

/**
 * Ciclo operativo de la incidencia. La revisión de cada miembro pertenece al reporte.
 */
public enum IncidentStatus {

    /** Expediente central desde el alta. */
    PENDING,
    /** Expediente derivado a una unidad municipal. */
    ASSIGNED_TO_DEPARTMENT,
    /** Trabajo asignado a un equipo o a un técnico. */
    WORK_ASSIGNED,
    /** Trabajo en curso. */
    IN_PROGRESS,
    /** Resolución registrada. */
    RESOLVED,
    /** Cierre definitivo. */
    CLOSED
}
