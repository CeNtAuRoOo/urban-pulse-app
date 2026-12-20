package es.grupo18.urbanpulse.organization.service;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Conflicto de unicidad del nombre o código de un departamento. */
public class DuplicateDepartmentException extends ApiException {

    /** Crea el error público sin incluir datos de la petición. */
    public DuplicateDepartmentException() {
        super(HttpStatus.CONFLICT, "DEPARTMENT_DUPLICATE", "Ya existe un departamento con ese nombre o código.");
    }
}
