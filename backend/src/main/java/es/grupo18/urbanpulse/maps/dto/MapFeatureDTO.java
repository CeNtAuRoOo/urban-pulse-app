package es.grupo18.urbanpulse.maps.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;

/**
 * Disjoint JSON variants. No incident entities or private detail DTOs cross this boundary.
 */
public sealed interface MapFeatureDTO {

    /**
     * Identifies the JSON variant.
     *
     * @return marker or cluster discriminator
     */
    String type();

    /**
     * Locates this feature in the viewport.
     *
     * @return authorized display position in WGS84
     */
    Coordinates coordinates();

    /**
     * WGS84 position visible to the requester.
     *
     * @param latitude  north coordinate in degrees
     * @param longitude east coordinate in degrees
     */
    record Coordinates(double latitude, double longitude) {
    }

    /**
     * Public classification of the incident.
     *
     * @param id   category identifier
     * @param name display name
     */
    record Category(UUID id, String name) {
    }

    /**
     * One operational incident at the precision granted to the requester.
     *
     * @param type                   marker discriminator
     * @param incidentId             operational incident identifier
     * @param title                  public label derived from the incident identifier
     * @param category               shared classification, if assigned
     * @param status                 operational status
     * @param priority               current priority, if decided
     * @param createdAt              time the incident was opened
     * @param coordinates            authorized operational or approximate position
     * @param coordinatePrecision    accuracy granted to this viewer
     * @param canAccessPrivateDetail whether the viewer may read the municipal incident dossier
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IncidentFeature(String type, UUID incidentId, String title, Category category, IncidentStatus status,
            IncidentPriority priority, Instant createdAt, Coordinates coordinates, String coordinatePrecision,
            boolean canAccessPrivateDetail) implements MapFeatureDTO {
    }

    /**
     * A graphical group of visible incidents in the same zoom cell.
     *
     * @param type          cluster discriminator
     * @param clusterId     stable grid cell identifier for the zoom level
     * @param coordinates   display position of the representative member
     * @param incidentCount number of distinct visible incidents in the cell
     */
    record ClusterFeature(String type, String clusterId, Coordinates coordinates, long incidentCount)
            implements MapFeatureDTO {
    }
}
