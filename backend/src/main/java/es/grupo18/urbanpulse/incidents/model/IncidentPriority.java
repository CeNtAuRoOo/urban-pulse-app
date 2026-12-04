package es.grupo18.urbanpulse.incidents.model;

/**
 * Niveles de prioridad en orden ascendente. El expediente carece de nivel hasta la primera decisión.
 */
public enum IncidentPriority {

    /** Prioridad baja. */
    LOW,
    /** Prioridad media. */
    MEDIUM,
    /** Prioridad alta. */
    HIGH,
    /** Máxima prioridad de la bandeja. */
    CRITICAL
}
