package es.grupo18.urbanpulse.audit.messaging;

/** Causa estable de cuarentena sin cuerpo del mensaje ni datos personales. */
public class InvalidEventException extends RuntimeException {
    /**
     * Señala un fallo permanente de contrato o una colisión de identidad.
     *
     * @param code motivo estable apto para el diagnóstico de cuarentena
     */
    public InvalidEventException(String code) { super(code); }
}
