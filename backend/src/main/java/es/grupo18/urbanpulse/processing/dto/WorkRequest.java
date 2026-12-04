package es.grupo18.urbanpulse.processing.dto;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.web.MunicipalRequestBinding;

import tools.jackson.databind.JsonNode;

/**
 * Decodifica las variantes sin convertir cadenas en números ni confundir null con omisión.
 *
 * @param version    versión del expediente
 * @param assignment trabajo observado
 * @param technician cuenta individual
 * @param team       equipo alternativo
 * @param target     transición solicitada
 * @param text       motivo o notas de resolución según la operación
 */
public record WorkRequest(long version, UUID assignment, UUID technician, UUID team, IncidentStatus target,
        String text) {

    /**
     * Alta o sustitución con un único destino.
     *
     * @param body objeto JSON de la petición
     * @return alta o sustitución con un único destino
     */
    public static WorkRequest assign(JsonNode body) {
        if (body.has("teamId") == body.has("technicianId"))
            throw malformed();
        var names = new HashSet<>(Set.of("reason", body.has("teamId") ? "teamId" : "technicianId"));
        if (body.has("expectedAssignmentId"))
            names.add("expectedAssignmentId");
        return read(body, names, null);
    }

    /**
     * Aceptación o retirada de un trabajo identificado en la ruta.
     *
     * @param body       objeto JSON de la petición
     * @param withdrawal indica si se exige motivo de retirada
     * @return aceptación o retirada de un trabajo identificado en la ruta
     */
    public static WorkRequest action(JsonNode body, boolean withdrawal) {
        return read(body, withdrawal ? Set.of("reason") : Set.of(), null);
    }

    /**
     * Transición explícita, con los campos exclusivos de su variante.
     *
     * @param body objeto JSON de la petición
     * @return transición explícita, con los campos exclusivos de su variante
     */
    public static WorkRequest change(JsonNode body) {
        return switch (body.path("toStatus").asString("")) {
        case "IN_PROGRESS" -> read(body, Set.of("toStatus", "assignmentId"), IncidentStatus.IN_PROGRESS);
        case "RESOLVED" -> read(body, Set.of("toStatus", "assignmentId", "resolutionNotes"), IncidentStatus.RESOLVED);
        case "ASSIGNED_TO_DEPARTMENT" -> read(body, Set.of("toStatus", "reason"),
                IncidentStatus.ASSIGNED_TO_DEPARTMENT);
        case "CLOSED" -> read(body, Set.of("toStatus", "reason"), IncidentStatus.CLOSED);
        default -> throw malformed();
        };
    }

    /** Comprueba presencia, tipo y conjunto exacto de propiedades antes de crear el comando. */
    private static WorkRequest read(JsonNode body, Set<String> fields, IncidentStatus target) {
        var version = body.path("expectedIncidentVersion");
        if (!body.isObject() || body.size() != fields.size() + 1 || !version.isIntegralNumber()
                || !version.canConvertToLong() || fields.stream().anyMatch(key -> !body.path(key).isString()))
            throw malformed();
        if (version.longValue() < 0)
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "Versión negativa.");
        return new WorkRequest(version.longValue(),
                uuid(body, target == null ? "expectedAssignmentId" : "assignmentId"), uuid(body, "technicianId"),
                uuid(body, "teamId"), target,
                body.path(target == IncidentStatus.RESOLVED ? "resolutionNotes" : "reason").asString(null));
    }

    /** Interpreta únicamente la representación canónica de UUID. */
    private static UUID uuid(JsonNode body, String name) {
        if (!body.has(name))
            return null;
        String value = body.get(name).asString();
        try {
            return MunicipalRequestBinding.parseUuid(value);
        } catch (IllegalArgumentException invalid) {
            throw malformed();
        }
    }

    /** Error estructural común a todas las variantes. */
    private static ApiException malformed() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Variante de trabajo no válida.");
    }
}
