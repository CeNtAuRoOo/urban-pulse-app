package es.grupo18.urbanpulse.auth.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import es.grupo18.urbanpulse.auth.model.EmailVerification;

/**
 * Repositorio JPA encargado del acceso y persistencia de las solicitudes de verificación del correo electrónico. Cada
 * solicitud se identifica mediante el UUID del usuario asociado y permite consultar, guardar, actualizar y eliminar su
 * código vigente.
 */
public interface EmailVerificationRepository extends JpaRepository<EmailVerification, UUID> {
    /**
     * Bloquea la solicitud después de la cuenta. El barrido de códigos omite la fila hasta el commit.
     *
     * @param userId titular cuya cuenta ya está bloqueada
     * @return solicitud vigente o caducada, o vacío si el barrido terminó primero
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<EmailVerification> findForUpdateByUserId(UUID userId);
}
