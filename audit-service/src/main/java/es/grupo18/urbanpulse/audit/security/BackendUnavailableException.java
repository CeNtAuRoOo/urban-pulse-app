package es.grupo18.urbanpulse.audit.security;

import es.grupo18.urbanpulse.audit.exception.ApiException;

/** Error saneado: no conserva cabeceras, cuerpo ni mensaje de la excepción HTTP original. */
public class BackendUnavailableException extends ApiException {
    public BackendUnavailableException() { super(503, "BACKEND_UNAVAILABLE", "Autorización temporalmente no disponible."); }
}
