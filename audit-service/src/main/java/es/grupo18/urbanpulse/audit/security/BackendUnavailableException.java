package es.grupo18.urbanpulse.audit.security;

import es.grupo18.urbanpulse.audit.exception.ApiException;

/**
 * Error saneado: no conserva cabeceras, cuerpo ni mensaje de la excepción HTTP
 * original.
 */
public class BackendUnavailableException extends ApiException {
    /**
     * Indica que no se pudo resolver el permiso. No autoriza devolver datos
     * calculados previamente.
     */
    public BackendUnavailableException() {
        super(503, "BACKEND_UNAVAILABLE", "Autorización temporalmente no disponible.");
    }
}
