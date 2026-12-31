package es.grupo18.urbanpulse.attachment.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import es.grupo18.urbanpulse.attachment.model.Attachment;

/**
 * Consultas privadas acotadas por reporte; el servicio comprueba visibilidad.
 */
public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    /**
     * Recupera la colección activa del padre, con desempate por identidad.
     *
     * @param reportId padre autorizado
     * @return activas en orden estable
     */
    List<Attachment> findByReport_IdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(UUID reportId);

    /**
     * Cuenta las plazas ocupadas, independientemente del autor.
     *
     * @param reportId padre bloqueado al reservar plaza
     * @return total activo de todos los autores
     */
    long countByReport_IdAndDeletedAtIsNull(UUID reportId);

    /**
     * Busca por identidad, pertenencia y ausencia de baja lógica.
     *
     * @param id       evidencia
     * @param reportId padre autorizado
     * @return activa solo si coincide la pareja
     */
    Optional<Attachment> findByIdAndReport_IdAndDeletedAtIsNull(UUID id, UUID reportId);

    /**
     * Busca incluso referencias retiradas para diagnosticar una confirmación incierta.
     *
     * @param storageKey clave interna del intento
     * @return si la referencia es visible en esta lectura
     */
    boolean existsByStorageKey(String storageKey);
}
