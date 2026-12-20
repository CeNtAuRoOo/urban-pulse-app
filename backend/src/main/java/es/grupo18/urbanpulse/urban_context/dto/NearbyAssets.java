package es.grupo18.urbanpulse.urban_context.dto;

import java.util.List;

/**
 * Selección espacial independiente del recorrido del catálogo.
 *
 * @param data hasta 500 activos más cercanos
 * @param hasMore hay al menos otro candidato dentro del radio y filtro aplicados
 */
public record NearbyAssets(List<UrbanAssetDTO> data, boolean hasMore) {
}
