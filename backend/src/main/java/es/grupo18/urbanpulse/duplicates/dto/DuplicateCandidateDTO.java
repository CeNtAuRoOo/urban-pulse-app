package es.grupo18.urbanpulse.duplicates.dto;

import java.util.List;
import java.util.UUID;

/**
 * Mejor pareja de observaciones para una sugerencia de duplicado.
 *
 * @param candidateIncidentId destino sugerido
 * @param score               similitud heurística entre cero y uno
 * @param distanceMeters      distancia Haversine de la pareja elegida
 * @param differenceHours     diferencia temporal absoluta de esa pareja
 * @param nonRejectedCount    respaldo total antes de saturar la puntuación
 * @param reasons             factores que contribuyeron al resultado
 */
public record DuplicateCandidateDTO(UUID candidateIncidentId, double score, double distanceMeters,
        double differenceHours, long nonRejectedCount, List<String> reasons) {
}
