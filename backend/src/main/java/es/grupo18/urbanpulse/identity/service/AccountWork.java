package es.grupo18.urbanpulse.identity.service;

import java.time.Instant;
import java.util.UUID;

/** Puerto de identidad para retirar trabajo dentro de la transacción de baja administrativa. */
public interface AccountWork {
    /**
     * Retira los trabajos que quedarían sin ejecutor.
     *
     * @param actor    administrador revalidado
     * @param target   cuenta bloqueada
     * @param previous modificación anterior de la cuenta
     * @return instante común de la baja y de los hechos de trabajo
     */
    Instant withdraw(UUID actor, UUID target, Instant previous);
}
