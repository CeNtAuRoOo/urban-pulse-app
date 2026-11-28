package es.grupo18.urbanpulse.maps.service;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Builds a public marker label from the operational identifier, independently of report content.
 */
@Component
public class MapTitlePolicy {

    /**
     * Formats the identifier shared by all reports associated with the marker.
     *
     * @param incidentId identifier of the operational incident
     * @return safe label shared by exact and approximate markers
     */
    public String visibleTitle(UUID incidentId) {
        return "Incidencia " + incidentId;
    }
}
