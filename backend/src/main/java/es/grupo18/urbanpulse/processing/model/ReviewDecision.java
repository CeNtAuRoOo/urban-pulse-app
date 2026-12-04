package es.grupo18.urbanpulse.processing.model;

/**
 * Decisión municipal que ProcessingService aplica con su transición atómica.
 */
public enum ReviewDecision {

    /** Confirma el reporte y lo incorpora al recuento de validados. */
    VALIDATE,
    /** Finaliza la revisión con un motivo de rechazo. */
    REJECT,
    /** Abre una solicitud que puede responder el titular del reporte. */
    REQUEST_INFORMATION
}
