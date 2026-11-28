package es.grupo18.urbanpulse.processing.api;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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
import es.grupo18.urbanpulse.processing.dto.DepartmentReferralPageDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponsePageDTO;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityDecisionPageDTO;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewOutcomeDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewPageDTO;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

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
    @PutMapping("/incidents/{incidentId}/department")
    public ResponseEntity<IncidentDTO> refer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId,
            @RequestBody ReferralRequest request) {
        return ok(service.refer(subject(jwt), version(jwt), incidentId, request));
    }

    /**
     * Consulta las decisiones internas del expediente en orden descendente.
     *
     * @param jwt        credencial de la sesión
     * @param incidentId expediente operativo
     * @param page       página desde uno
     * @param pageSize   número máximo de decisiones
     * @param parameters claves aceptadas de paginación
     * @return historial y metadatos del mismo expediente
     */
    @GetMapping("/incidents/{incidentId}/department-referrals")
    public ResponseEntity<DepartmentReferralPageDTO> referrals(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam Map<String, String> parameters) {
        if (!Set.of("page", "pageSize").containsAll(parameters.keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
        }
        return ok(service.referrals(subject(jwt), version(jwt), incidentId, page, pageSize));
    }

    /**
     * Comprueba la pareja expediente y decisión antes de proyectar el historial.
     *
     * @param jwt        credencial de la sesión
     * @param incidentId expediente operativo
     * @param referralId UUID de la decisión
     * @return decisión interna en el expediente autorizado
     */
    @GetMapping("/incidents/{incidentId}/department-referrals/{referralId}")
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
    @PostMapping("/reports/{reportId}/reviews")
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
     * @param page       página desde uno
     * @param pageSize   máximo cien
     * @param parameters solo paginación
     * @return página privada con totales filtrados
     */
    @GetMapping("/reports/{reportId}/reviews")
    public ResponseEntity<ReviewPageDTO> reviews(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam Map<String, String> parameters) {
        if (!Set.of("page", "pageSize").containsAll(parameters.keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
        }
        return ok(service.reviews(subject(jwt), version(jwt), reportId, page, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otro reporte.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping("/reports/{reportId}/reviews/{resourceId}")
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
    @PostMapping("/incidents/{incidentId}/priority-decisions")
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
     * @param page       página desde uno
     * @param pageSize   máximo cien
     * @param parameters solo paginación
     * @return página privada con totales filtrados
     */
    @GetMapping("/incidents/{incidentId}/priority-decisions")
    public ResponseEntity<PriorityDecisionPageDTO> priorities(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID incidentId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam Map<String, String> parameters) {
        if (!Set.of("page", "pageSize").containsAll(parameters.keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
        }
        return ok(service.priorities(subject(jwt), version(jwt), incidentId, page, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otra incidencia.
     *
     * @param jwt        identidad
     * @param incidentId padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping("/incidents/{incidentId}/priority-decisions/{resourceId}")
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
    @PostMapping("/reports/{reportId}/information-responses")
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
     * @param page       página desde uno
     * @param pageSize   máximo cien
     * @param parameters solo paginación
     * @return página privada con totales filtrados
     */
    @GetMapping("/reports/{reportId}/information-responses")
    public ResponseEntity<InformationResponsePageDTO> responses(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam Map<String, String> parameters) {
        if (!Set.of("page", "pageSize").containsAll(parameters.keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
        }
        return ok(service.responses(subject(jwt), version(jwt), reportId, page, pageSize));
    }

    /**
     * Consulta la pareja exacta, ocultando recursos de otro reporte.
     *
     * @param jwt        identidad
     * @param reportId   padre
     * @param resourceId recurso anidado
     * @return detalle autorizado
     */
    @GetMapping("/reports/{reportId}/information-responses/{resourceId}")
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
    @GetMapping("/reports/{reportId}/review-outcome")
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
