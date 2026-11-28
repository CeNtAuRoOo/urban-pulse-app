package es.grupo18.urbanpulse.duplicates.dto;

import java.util.UUID;

import lombok.Getter;
import lombok.Setter;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

/** Campos de la decisión y presencia explícita de la variante de clasificación. */
@JsonAutoDetect(getterVisibility = JsonAutoDetect.Visibility.NONE, isGetterVisibility = JsonAutoDetect.Visibility.NONE)
@Getter
public class ReassociationRequest {

    /** Destino elegido, independiente de la lista de sugerencias. */
    @Setter
    private UUID incidentId;
    /** Identidad del origen que observó el cliente. */
    @Setter
    private UUID sourceIncidentId;
    /** Versión del reporte observado. */
    @Setter
    private Long expectedReportVersion;
    /** Versión esperada del origen. */
    @Setter
    private Long expectedSourceIncidentVersion;
    /** Versión esperada del destino. */
    @Setter
    private Long expectedTargetIncidentVersion;
    /** Clasificación común opcional, sujeta a la variante de la operación. */
    private UUID categoryId;
    /** Distingue un campo omitido de un null explícito. */
    private boolean categoryPresent;

    /** Inicia una solicitud JSON sin categoría para distinguir la omisión del campo. */
    public ReassociationRequest() {
    }

    /**
     * Distingue la ausencia de categoría de su envío explícito.
     *
     * @param id categoría recibida, incluido null para validar la variante
     */
    @JsonSetter
    public void setCategoryId(UUID id) {
        categoryId = id;
        categoryPresent = true;
    }
}
