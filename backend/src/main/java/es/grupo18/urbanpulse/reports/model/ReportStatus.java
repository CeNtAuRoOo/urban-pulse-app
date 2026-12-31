package es.grupo18.urbanpulse.reports.model;

/**
 * Ciclo de revisión del contenido individual del informante.
 */
public enum ReportStatus {

    /** Reporte pendiente de revisión. */
    REPORTED,
    /** El informante tiene una solicitud de información abierta. */
    AWAITING_INFORMATION,
    /** El Ayuntamiento ha confirmado el reporte. */
    VALIDATED,
    /** El Ayuntamiento ha rechazado el reporte. */
    REJECTED;

    /**
     * Comprueba la transición individual de revisión solicitada.
     *
     * @param target destino propuesto por la revisión o la respuesta del informante
     * @return si la transición pertenece al ciclo de revisión
     */
    public boolean allows(ReportStatus target) {
        return switch (this) {
        case REPORTED -> target == AWAITING_INFORMATION || target == VALIDATED || target == REJECTED;
        case AWAITING_INFORMATION -> target == REPORTED || target == REJECTED;
        case VALIDATED, REJECTED -> false;
        };
    }
}
