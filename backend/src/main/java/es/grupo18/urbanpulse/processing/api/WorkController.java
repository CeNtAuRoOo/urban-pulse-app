package es.grupo18.urbanpulse.processing.api;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;

import java.net.URI;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.processing.dto.WorkRequest;
import es.grupo18.urbanpulse.processing.model.Assignment;
import es.grupo18.urbanpulse.processing.model.IncidentStatusChange;
import es.grupo18.urbanpulse.processing.service.WorkQueries;
import es.grupo18.urbanpulse.processing.service.WorkService;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;

/** Operaciones de trabajo con autorización contextual en el servicio. */
@RestController
@RequestMapping("/api/v1/incidents")
@PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
public class WorkController {
    private final WorkService work;
    private final WorkQueries queries;
    private final IncidentService incidents;

    /**
     * Dependencias de la operación municipal.
     *
     * @param work      operaciones de escritura
     * @param queries   consultas autorizadas
     * @param incidents consulta de expedientes
     */
    WorkController(WorkService work, WorkQueries queries, IncidentService incidents) {
        this.work = work;
        this.queries = queries;
        this.incidents = incidents;
    }

    /**
     * Consulta la cola de ejecución sin ampliar el ámbito por roles globales.
     *
     * @param jwt          credencial autenticada
     * @param page         página solicitada
     * @param pageSize     máximo de hechos por página
     * @param status       estado del expediente
     * @param departmentId departamento responsable
     * @param priority     nivel operativo
     * @param sort         criterio de prioridad
     * @param accepted     aceptación colectiva o individual
     * @return bandeja técnica independiente del ámbito administrativo
     */
    @GetMapping(value = "/assigned-to-me", produces = "application/json;charset=UTF-8")
    public ResponseEntity<OffsetPage<IncidentDTO>> assigned(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) IncidentStatus status, @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) IncidentPriority priority, @RequestParam(required = false) String sort,
            @RequestParam(required = false) String accepted) {
        if (accepted != null && !Set.of("true", "false").contains(accepted))
            throw invalid();
        return ok(incidents.assigned(subject(jwt), version(jwt), page, pageSize, departmentId, status, priority,
                accepted == null ? null : Boolean.valueOf(accepted), sort));
    }

    /**
     * Alta inicial o reemplazo.
     *
     * @param jwt        credencial autenticada
     * @param incidentId expediente solicitado
     * @param body       objeto JSON de la petición
     * @return alta inicial o reemplazo
     */
    @PostMapping(value = "/{incidentId}/assignments", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<Assignment> assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @RequestBody JsonNode body) {
        var result = work.assign(scope(jwt, incidentId), WorkRequest.assign(body));
        return created(incidentId, "assignments", result.id(), result);
    }

    /**
     * Aceptación efectiva.
     *
     * @param jwt          credencial autenticada
     * @param incidentId   expediente solicitado
     * @param assignmentId trabajo observado
     * @param body         objeto JSON de la petición
     * @return aceptación efectiva
     */
    @PostMapping(value = "/{incidentId}/assignments/{assignmentId}/acceptance", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<Assignment> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @RequestBody JsonNode body) {
        return ok(work.accept(scope(jwt, incidentId), assignmentId, WorkRequest.action(body, false)));
    }

    /**
     * Trabajo retirado.
     *
     * @param jwt          credencial autenticada
     * @param incidentId   expediente solicitado
     * @param assignmentId trabajo observado
     * @param body         objeto JSON de la petición
     * @return trabajo retirado
     */
    @PostMapping(value = "/{incidentId}/assignments/{assignmentId}/termination", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<Assignment> withdraw(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId, @RequestBody JsonNode body) {
        return ok(work.withdraw(scope(jwt, incidentId), assignmentId, WorkRequest.action(body, true)));
    }

    /**
     * Hecho creado incluso si la resolución extingue el permiso posterior.
     *
     * @param jwt        credencial autenticada
     * @param incidentId expediente solicitado
     * @param body       objeto JSON de la petición
     * @return hecho creado incluso si la resolución extingue el permiso posterior
     */
    @PostMapping(value = "/{incidentId}/status-changes", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<IncidentStatusChange> change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @RequestBody JsonNode body) {
        var result = work.change(scope(jwt, incidentId), WorkRequest.change(body));
        return created(incidentId, "status-changes", result.id(), result);
    }

    /**
     * Consulta la historia de distribución del expediente.
     *
     * @param jwt        credencial autenticada
     * @param cursor continuación opaca de la colección
     * @param pageSize   máximo de hechos por página
     * @param incidentId expediente consultado
     * @return trabajos visibles
     */
    @GetMapping(value = "/{incidentId}/assignments", produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<Assignment>> assignments(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(queries.assignments(scope(jwt, incidentId), cursor, pageSize));
    }

    /**
     * Trabajo de este expediente.
     *
     * @param jwt          credencial autenticada
     * @param incidentId   expediente solicitado
     * @param assignmentId trabajo observado
     * @return trabajo de este expediente
     */
    @GetMapping(value = "/{incidentId}/assignments/{assignmentId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<Assignment> assignment(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID assignmentId) {
        return ok(queries.assignment(scope(jwt, incidentId), assignmentId));
    }

    /**
     * Consulta los cambios de estado del expediente.
     *
     * @param jwt        credencial autenticada
     * @param cursor continuación opaca de la colección
     * @param pageSize   máximo de hechos por página
     * @param incidentId expediente consultado
     * @return transiciones visibles
     */
    @GetMapping(value = "/{incidentId}/status-changes", produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<IncidentStatusChange>> changes(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(queries.changes(scope(jwt, incidentId), cursor, pageSize));
    }

    /**
     * Transición de este expediente.
     *
     * @param jwt            credencial autenticada
     * @param incidentId     expediente solicitado
     * @param statusChangeId transición solicitada
     * @return transición de este expediente
     */
    @GetMapping(value = "/{incidentId}/status-changes/{statusChangeId}",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<IncidentStatusChange> change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID statusChangeId) {
        return ok(queries.change(scope(jwt, incidentId), statusChangeId));
    }

    /** Restringe los parámetros a los específicos de la ruta. */
    private Scope scope(Jwt jwt, UUID id) {
        return new Scope(subject(jwt), version(jwt), id);
    }

    /** Error de filtro común. */
    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
    }

    /** Respuesta privada de consulta o acción. */
    private static <T> ResponseEntity<T> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }

    /** Referencia subordinada al hecho persistido. */
    private static <T> ResponseEntity<T> created(UUID parent, String path, UUID id, T result) {
        return ResponseEntity.created(URI.create("/api/v1/incidents/" + parent + "/" + path + "/" + id))
                .cacheControl(CacheControl.noStore()).body(result);
    }
}
