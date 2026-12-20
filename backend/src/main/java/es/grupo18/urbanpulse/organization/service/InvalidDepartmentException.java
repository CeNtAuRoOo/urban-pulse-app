package es.grupo18.urbanpulse.organization.service;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Incumplimiento de una validación de negocio de departamentos. */
public class InvalidDepartmentException extends ApiException {

    /**
     * Expresa un incumplimiento del contrato de una unidad municipal.
     *
     * @param message regla de catálogo incumplida, sin datos de la petición
     */
    public InvalidDepartmentException(String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", message);
    }
}
