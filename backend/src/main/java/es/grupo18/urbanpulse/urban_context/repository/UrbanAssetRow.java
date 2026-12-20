package es.grupo18.urbanpulse.urban_context.repository;

import org.geolatte.geom.Geometry;

/**
 * Selección pública de cartografía. La geometría se consume en la petición, sin modificarla.
 *
 * @param id clave de catálogo
 * @param sourceTable tipo de origen
 * @param name denominación opcional
 * @param category categoría de origen
 * @param description información pública
 * @param geom geometría en ETRS89 / UTM 30N
 */
public record UrbanAssetRow(Long id, String sourceTable, String name, String category, String description, Geometry<?> geom) {
}
