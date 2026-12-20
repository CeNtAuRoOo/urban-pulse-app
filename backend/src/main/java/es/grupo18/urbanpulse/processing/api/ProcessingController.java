package es.grupo18.urbanpulse.processing.api;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.processing.dto.DepartmentReferralDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewOutcomeDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

import lombok.RequiredArgsConstructor;

/**
 * Revisión de reportes, prioridades, derivaciones e historiales. El servicio revalida la competencia en cada operación.
 */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
@RequiredArgsConstructor
public class ProcessingController {

    /** Casos de uso transaccionales. */
    private final ProcessingService service;

    /**
     * Deriva el expediente o lo transfiere mientras el trabajo sigue sin distribuir.
     *
     * @param jwt        credencial de la sesión
     * @param incidentId expediente operativo
     * @param request    destino, motivo y versión operativa
     * @return expediente tras la decisión o su representación vigente en la misma asignación
     */
    @PutMapping(value = "/incidents/{incidentId}/department", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<IncidentDTO> refer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @RequestBody ReferralRequest request) {
        return ok(service.refer(subject(jwt), version(jwt), incidentId, request));
    }

    /**
     * Consulta las decisiones internas del expediente en orden descendente.
     *
     * @param jwt        credencial de la sesión
     * @param incidentId expediente operativo
     * @param cursor     continuación de la colección o null al inicio
     * @param pageSize   número máximo de decisiones
     * @return historial y metadatos del mismo expediente
     */
    @GetMapping(value = "/incidents/{incidentId}/department-referrals",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<DepartmentReferralDTO>> referrals(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(service.referrals(subject(jwt), version(jwt), incidentId, cursor, pageSize));
    }

    /**
     * Comprueba la pareja expediente y decisión antes de proyectar el historial.
     *
     * @param jwt        credencial de la sesión
     * @param incidentId expediente operativo
     * @param referralId UUID de la decisión
     * @return decisión interna en el expediente autorizado
     */
    @GetMapping(value = "/incidents/{incidentId}/department-referrals/{referralId}",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<DepartmentReferralDTO> referral(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @PathVariable UUID referralId) {
        return ok(service.referral(subject(jwt), version(jwt), incidentId, referralId));
    }

    /**
     * Crea un recurso y devuelve una Location consultable.
     *
     * @param jwt      identidad
     * @param reportId padre
     * @param request  datos estrictos
     * @return 201 tras confirmar la transacción
     */
    @PostMapping(value = "/reports/{reportId}/reviews", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<ReviewDTO> createReviewDTO(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestBody ReviewRequest request) {
        var result = service.review(subject(jwt), version(jwt), reportId, request);
        return ResponseEntity.created(URI.create("/api/v1/reports/" + reportId + "/reviews/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Consulta una colección autorizada en SQL.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param cursor     continuación de la colección o null al inicio
     * @param pageSize   máximo cien
     * @return página privada con totales filtrados
     */
    @GetMapping(value = "/reports/{reportId}/reviews", produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<ReviewDTO>> reviews(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int pageSize) {
        return ok(service.reviews(subject(jwt), version(jwt), reportId, cursor, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otro reporte.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping(value = "/reports/{reportId}/reviews/{resourceId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<ReviewDTO> review(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @PathVariable UUID resourceId) {
        return ok(service.review(subject(jwt), version(jwt), reportId, resourceId));
    }

    /**
     * Crea un recurso y devuelve una Location consultable.
     *
     * @param jwt        identidad
     * @param incidentId padre
     * @param request    datos estrictos
     * @return 201 tras confirmar la transacción
     */
    @PostMapping(value = "/incidents/{incidentId}/priority-decisions", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<PriorityDecisionDTO> createPriorityDecisionDTO(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestBody PriorityRequest request) {
        var result = service.prioritize(subject(jwt), version(jwt), incidentId, request);
        return ResponseEntity
                .created(URI.create("/api/v1/incidents/" + incidentId + "/priority-decisions/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Consulta una colección autorizada en SQL.
     *
     * @param jwt        identidad
     * @param incidentId padre
     * @param cursor     continuación de la colección o null al inicio
     * @param pageSize   máximo cien
     * @return página privada con totales filtrados
     */
    @GetMapping(value = "/incidents/{incidentId}/priority-decisions",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<PriorityDecisionDTO>> priorities(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(service.priorities(subject(jwt), version(jwt), incidentId, cursor, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otra incidencia.
     *
     * @param jwt        identidad
     * @param incidentId padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping(value = "/incidents/{incidentId}/priority-decisions/{resourceId}",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<PriorityDecisionDTO> priority(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @PathVariable UUID resourceId) {
        return ok(service.priority(subject(jwt), version(jwt), incidentId, resourceId));
    }

    /**
     * Crea un recurso y devuelve una Location consultable.
     *
     * @param jwt      identidad
     * @param reportId padre
     * @param request  datos estrictos
     * @return 201 tras confirmar la transacción
     */
    @PostMapping(value = "/reports/{reportId}/information-responses", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<InformationResponseDTO> createInformationResponseDTO(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId, @RequestBody InformationResponseRequest request) {
        var result = service.respond(subject(jwt), version(jwt), reportId, request);
        return ResponseEntity
                .created(URI.create("/api/v1/reports/" + reportId + "/information-responses/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Consulta una colección autorizada en SQL.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param cursor     continuación de la colección o null al inicio
     * @param pageSize   máximo cien
     * @return página privada con totales filtrados
     */
    @GetMapping(value = "/reports/{reportId}/information-responses",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<InformationResponseDTO>> responses(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(service.responses(subject(jwt), version(jwt), reportId, cursor, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otro reporte.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping(value = "/reports/{reportId}/information-responses/{resourceId}",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<InformationResponseDTO> response(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId, @PathVariable UUID resourceId) {
        return ok(service.response(subject(jwt), version(jwt), reportId, resourceId));
    }

    /**
     * Consulta el resultado ciudadano sin identificar al personal.
     *
     * @param jwt      identidad
     * @param reportId padre
     * @return 200 con latestReview:null antes de cualquier revisión
     */
    @GetMapping(value = "/reports/{reportId}/review-outcome", produces = "application/json;charset=UTF-8")
    public ResponseEntity<ReviewOutcomeDTO> outcome(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId) {
        return ok(service.outcome(subject(jwt), version(jwt), reportId));
    }

    /**
     * Devuelve identidad desde el conversor compartido.
     *
     * @param jwt token
     * @return identidad desde el conversor compartido
     */
    private static UUID subject(Jwt jwt) {
        return DatabaseJwtAuthenticationConverter.subject(jwt);
    }

    /**
     * Devuelve versión de seguridad.
     *
     * @param jwt token
     * @return versión de seguridad
     */
    private static long version(Jwt jwt) {
        return DatabaseJwtAuthenticationConverter.version(jwt);
    }

    /**
     * Devuelve respuesta privada.
     *
     * @param body DTO autorizado
     * @param <T>  tipo de DTO
     * @return respuesta privada
     */
    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
