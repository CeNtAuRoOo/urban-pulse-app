package es.grupo18.urbanpulse.processing.dto;

import java.util.UUID;

import lombok.Getter;
import lombok.Setter;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

/** Campos de la decisión y presencia explícita de la variante de clasificación. */
@JsonAutoDetect(getterVisibility = JsonAutoDetect.Visibility.NONE, isGetterVisibility = JsonAutoDetect.Visibility.NONE)
@Getter
public class ReferralRequest {

    /** Unidad de destino. */
    @Setter
    private UUID departmentId;
    /** Justificación interna de la decisión. */
    @Setter
    private String reason;
    /** Versión observada antes de derivar. */
    @Setter
    private Long expectedIncidentVersion;
    /** Clasificación común opcional, sujeta a la variante de la operación. */
    private UUID categoryId;
    /** Se conserva la presencia para rechazar reclasificaciones en transferencias. */
    private boolean categoryPresent;

    /** Inicia una solicitud JSON sin categoría para distinguir la omisión del campo. */
    public ReferralRequest() {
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
