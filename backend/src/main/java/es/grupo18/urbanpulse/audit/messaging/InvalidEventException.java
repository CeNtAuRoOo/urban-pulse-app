package es.grupo18.urbanpulse.audit.messaging;

/** Causa estable de cuarentena sin cuerpo del mensaje ni datos personales. */
public class InvalidEventException extends RuntimeException {
    public InvalidEventException(String code) { super(code); }
}
