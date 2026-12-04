package es.grupo18.urbanpulse.organization.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonSetter;

/** Parche de catálogo condicionado a la versión que se consultó. */
public class EditTeamRequest extends PatchDepartmentRequest {
    private Long expectedVersion;

    /** Construye un parche vacío para deserializar las propiedades presentes. */
    public EditTeamRequest() {
    }

    /**
     * Construye una edición desde el servicio, usando null para las propiedades omitidas.
     *
     * @param expectedVersion versión observada
     * @param name            nombre propuesto
     * @param code            código municipal
     * @param description     descripción opcional
     * @param active          estado del catálogo
     */
    @JsonCreator(mode = JsonCreator.Mode.DISABLED)
    public EditTeamRequest(Long expectedVersion, String name, String code, String description, Boolean active) {
        super(name, code, description, active);
        this.expectedVersion = expectedVersion;
    }

    /**
     * Vincula la precondición incluida en el cuerpo JSON.
     *
     * @param version versión que presentó el cliente
     */
    @JsonSetter("expectedVersion")
    public void setExpectedVersion(Long version) {
        expectedVersion = version;
    }

    /**
     * Expone la precondición al servicio de catálogo.
     *
     * @return versión que debe seguir vigente al adquirir el bloqueo
     */
    public Long expectedVersion() {
        return expectedVersion;
    }
}
