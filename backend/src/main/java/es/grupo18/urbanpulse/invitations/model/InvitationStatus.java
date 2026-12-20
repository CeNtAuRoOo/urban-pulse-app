package es.grupo18.urbanpulse.invitations.model;

/**
 * Estado calculado a partir del instante de consulta y los hechos de la invitación.
 */
public enum InvitationStatus {

    /** Sin canje ni revocación y anterior a la caducidad. El canje exige además haber alcanzado la emisión. */
    ACTIVE,
    /** Ya generó la concesión del rol o la pertenencia. */
    REDEEMED,
    /** Se retiró la autorización antes del canje. */
    REVOKED,
    /** Se alcanzó el límite superior de vigencia sin canje ni revocación. */
    EXPIRED
}
