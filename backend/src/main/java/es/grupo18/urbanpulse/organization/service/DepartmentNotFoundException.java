package es.grupo18.urbanpulse.organization.service;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Ausencia de la unidad municipal solicitada. */
public class DepartmentNotFoundException extends ApiException {

    /** Crea el error público sin incluir datos de la petición. */
    public DepartmentNotFoundException() {
        super(HttpStatus.NOT_FOUND, "DEPARTMENT_NOT_FOUND", "Departamento no encontrado.");
    }
}
