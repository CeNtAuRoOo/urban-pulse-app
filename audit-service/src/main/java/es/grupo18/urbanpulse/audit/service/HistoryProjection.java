package es.grupo18.urbanpulse.audit.service;

import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import es.grupo18.urbanpulse.audit.dto.*;
import es.grupo18.urbanpulse.audit.security.AuthorizedContext;

/**
 * Proyecta textos propios y campos cerrados sin traslado de resúmenes ni actores municipales.
 */
@Component
public class HistoryProjection {
    /**
     * Proyecta de nuevo cada hecho al repetir la lectura. Los textos se construyen aquí y
     * solo se identifica al informante cuando el dominio lo autoriza y coincide con el actor.
     * Los nombres de destino proceden del contexto, con texto neutro si falta una etiqueta.
     *
     * @param event hecho previamente seleccionado como comunicable
     * @param state autorización actual para el reporte y su tramo de asociación
     * @return proyección funcional sin identidad de personal ni notas internas
     * @throws IllegalStateException si se recibe una acción, decisión o transición no comunicable
     */
    public HistoryEventDTO project(EventDTO event, AuthorizedContext state) {
        String type;
        String summary;
        Map<String, String> details = Map.of();
        HistoryEventDTO.Actor actor = null;
        switch (event.action()) {
            case "REPORT_CREATED", "REPORT_UPDATED" -> {
                boolean created = event.action().equals("REPORT_CREATED");
                type = created ? "CREATED" : "UPDATED";
                summary = created ? "Reporte registrado." : "Reporte corregido.";
                details = Map.of("version", event.details().get("version"));
                actor = reporter(event, state);
            }
            case "REPORT_REVIEWED" -> {
                type = "REVIEWED";
                String decision = event.details().get("decision");
                summary = switch (decision) {
                    case "VALIDATE" -> "Reporte validado.";
                    case "REJECT" -> "Reporte rechazado.";
                    case "REQUEST_INFORMATION" -> "Información adicional solicitada.";
                    default -> throw new IllegalStateException("Unsupported review");
                };
                details = decision.equals("VALIDATE") ? Map.of("decision", decision)
                    : Map.of("decision", decision, "reason", event.details().get("reason"));
            }
            case "REPORT_INFORMATION_RESPONDED" -> {
                type = "INFORMATION_RESPONDED"; summary = "Información adicional recibida."; actor = reporter(event, state);
            }
            case "INCIDENT_PRIORITY_CHANGED" -> {
                type = "PRIORITY_CHANGED"; summary = "Prioridad de la incidencia actualizada.";
                details = Map.of("priority", event.details().get("priority"));
            }
            case "DEPARTMENT_REFERRED", "DEPARTMENT_TRANSFERRED" -> {
                type = event.action(); summary = type.equals("DEPARTMENT_REFERRED") ? "Incidencia derivada." : "Incidencia transferida.";
                UUID department = UUID.fromString(event.details().get("toDepartmentId"));
                details = Map.of("departmentId", department.toString(), "departmentName",
                    state.history().departmentNames().getOrDefault(department, "Departamento no disponible"));
            }
            case "INCIDENT_STATUS_CHANGED" -> {
                type = event.details().get("toStatus");
                if (type.equals("ASSIGNED_TO_DEPARTMENT") && event.details().get("fromStatus").equals("RESOLVED")) type="REOPENED";
                summary = switch(type) {
                    case "WORK_ASSIGNED" -> "Trabajo asignado.";
                    case "IN_PROGRESS" -> "Trabajo en curso.";
                    case "ASSIGNED_TO_DEPARTMENT" -> "Incidencia pendiente de asignación de trabajo.";
                    case "RESOLVED" -> "Incidencia resuelta.";
                    case "REOPENED" -> "Incidencia reabierta.";
                    case "CLOSED" -> "Incidencia cerrada.";
                    default -> throw new IllegalStateException("Non-public transition");
                };
            }
            default -> throw new IllegalStateException("Non-public event");
        }
        return new HistoryEventDTO(event.id(), type, event.occurredAt(), actor, summary, details);
    }
    private HistoryEventDTO.Actor reporter(EventDTO event, AuthorizedContext state) {
        var report = state.history();
        return report.identifyReporter() && report.visibleReporter().id().equals(event.actorUserId())
            ? report.visibleReporter() : null;
    }
}
