package es.grupo18.urbanpulse.maps.dto;

import java.util.List;

/**
 * Complete set of graphical features in an authorized viewport.
 *
 * @param items          individual markers and clusters
 * @param count          number of graphical features
 * @param totalIncidents number of distinct operational incidents represented
 */
public record MapIncidentsDTO(List<MapFeatureDTO> items, int count, long totalIncidents) {

    /** Takes an immutable snapshot of the returned features. */
    public MapIncidentsDTO {
        items = List.copyOf(items);
    }
}
