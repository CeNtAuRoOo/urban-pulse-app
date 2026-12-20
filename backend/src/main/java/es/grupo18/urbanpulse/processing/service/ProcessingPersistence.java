package es.grupo18.urbanpulse.processing.service;

import jakarta.persistence.EntityManager;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Repository;

/**
 * Contexto de persistencia compartido por los comandos de tramitación. El estereotipo de repositorio conserva la
 * traducción Spring de los conflictos optimistas.
 */
@Repository
@RequiredArgsConstructor
class ProcessingPersistence {
    private final EntityManager entities;

    /** Obtiene la versión persistida de todos los agregados modificados antes de emitir los hechos. */
    void flush() {
        entities.flush();
    }

    /** Relee el catálogo tras adquirir su bloqueo, incluso si estaba ya en el contexto. */
    void refresh(Object locked) {
        entities.refresh(locked);
    }
}
