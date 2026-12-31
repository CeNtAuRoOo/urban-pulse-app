package es.grupo18.urbanpulse.categories.dto;

import java.util.UUID;

import es.grupo18.urbanpulse.categories.model.Category;

/**
 * Proyección pública del catálogo, independiente de JPA.
 *
 * @param id          identidad UUIDv7 estable
 * @param name        nombre recortado y único sin distinguir mayúsculas
 * @param description texto opcional; la clave se serializa incluso cuando vale null
 * @param active      estado que permite desactivar sin eliminar
 */
public record CategoryResponse(UUID id, String name, String description, boolean active) {

    /**
     * Proyección común del catálogo y los detalles de reporte e incidencia.
     *
     * @param category categoría ya recuperada, opcional
     * @return null si el recurso aún carece de categoría, o sus cuatro atributos públicos
     */
    public static CategoryResponse from(Category category) {
        return category == null ? null
                : new CategoryResponse(category.getId(), category.getName(), category.getDescription(),
                        category.isActive());
    }
}
