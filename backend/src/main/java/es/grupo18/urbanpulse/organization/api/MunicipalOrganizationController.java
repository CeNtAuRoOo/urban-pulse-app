package es.grupo18.urbanpulse.organization.api;

import java.net.URI;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.EditTeamRequest;
import es.grupo18.urbanpulse.organization.dto.EndedMembershipDTO;
import es.grupo18.urbanpulse.organization.dto.TechnicianDTO;
import es.grupo18.urbanpulse.organization.model.Team;
import es.grupo18.urbanpulse.organization.model.TeamMembership;
import es.grupo18.urbanpulse.organization.service.MunicipalOrganization;
import es.grupo18.urbanpulse.organization.service.MunicipalOrganization.Scope;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.ProblemDetailFactory;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;
import es.grupo18.urbanpulse.shared.web.HttpRequestPolicy;

/** Recursos privados del catálogo municipal y gestión contextual de episodios. */
@RestController
@RequestMapping("/api/v1/departments/{departmentId}")
public class MunicipalOrganizationController {
    private final MunicipalOrganization service;
    private final ProblemDetailFactory problems;

    /**
     * Recibe el servicio contextual y la fábrica de respuestas de error.
     *
     * @param service  administración de organización
     * @param problems errores del contrato HTTP
     */
    public MunicipalOrganizationController(MunicipalOrganization service, ProblemDetailFactory problems) {
        this.problems = problems;
        this.service = service;
    }

    /**
     * Alta de una adscripción.
     *
     * @param departmentMembershipId identidad exacta del episodio técnico
     */
    public record JoinRequest(String departmentMembershipId) {
    }

    /**
     * Consulta los equipos del departamento.
     *
     * @param page página solicitada desde uno
     * @param pageSize tamaño de la página
     * @param active filtro de actividad
     * @param eligible filtro de elegibilidad
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @return respuesta privada
     */
    @GetMapping(value = "/teams", produces = "application/json;charset=UTF-8")
    public ResponseEntity<OffsetPage<Team>> teams(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean eligible) {
        var result = service.teams(scope(jwt, departmentId), page, pageSize, active, eligible);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Crea un equipo vacío.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param request      datos de la operación
     * @return respuesta privada
     */
    @PostMapping(value = "/teams", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<Team> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId, @RequestBody CreateDepartmentRequest request) {
        var result = service.create(scope(jwt, departmentId), request);
        return ResponseEntity.created(URI.create("/api/v1/departments/" + departmentId + "/teams/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Consulta un equipo por su identidad.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @return respuesta privada
     */
    @GetMapping(value = "/teams/{teamId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<Team> team(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID teamId) {
        var result = service.team(scope(jwt, departmentId), teamId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Modifica el catálogo con la versión observada.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @param request      datos de la operación
     * @return respuesta privada
     */
    @PatchMapping(value = "/teams/{teamId}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<Team> edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID teamId,
            @RequestBody EditTeamRequest request) {
        var result = service.edit(scope(jwt, departmentId), teamId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Lista las adscripciones del equipo.
     *
     * @param page página solicitada desde uno
     * @param pageSize tamaño de la página
     * @param active filtro de actividad
     * @param eligible filtro de elegibilidad
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @return respuesta privada
     */
    @GetMapping(value = "/teams/{teamId}/members", produces = "application/json;charset=UTF-8")
    public ResponseEntity<OffsetPage<TeamMembership>> members(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID departmentId, @PathVariable UUID teamId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean eligible) {
        var result = service.members(scope(jwt, departmentId), teamId, page, pageSize, active, eligible);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Incorpora un episodio técnico al equipo.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @param request      datos de la operación
     * @return respuesta privada
     */
    @PostMapping(value = "/teams/{teamId}/members", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<TeamMembership> join(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID teamId,
            @RequestBody JoinRequest request) {
        var result = service.join(scope(jwt, departmentId), teamId, episode(request));
        return ResponseEntity
                .created(URI
                        .create("/api/v1/departments/" + departmentId + "/teams/" + teamId + "/members/" + result.id()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Recupera una adscripción bajo sus padres.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @param membershipId identidad del recurso anidado
     * @return respuesta privada
     */
    @GetMapping(value = "/teams/{teamId}/members/{membershipId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<TeamMembership> member(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID teamId, @PathVariable UUID membershipId) {
        var result = service.member(scope(jwt, departmentId), teamId, membershipId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Finaliza una adscripción al equipo.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param teamId       identidad del recurso anidado
     * @param membershipId identidad del recurso anidado
     * @param body         cuerpo ausente en la terminación
     * @return respuesta privada
     */
    @PostMapping(value = "/teams/{teamId}/members/{membershipId}/termination",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<TeamMembership> leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID teamId, @PathVariable UUID membershipId, @RequestBody(required = false) byte[] body) {
        if (body != null) {
            throw badRequest();
        }
        var result = service.leave(scope(jwt, departmentId), teamId, membershipId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Revoca el episodio departamental y sus adscripciones.
     *
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @param membershipId identidad del recurso anidado
     * @param body         cuerpo ausente en la terminación
     * @return respuesta privada
     */
    @PostMapping(value = "/memberships/{membershipId}/termination", produces = "application/json;charset=UTF-8")
    public ResponseEntity<EndedMembershipDTO> end(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departmentId,
            @PathVariable UUID membershipId,
            @RequestBody(required = false) byte[] body) {
        if (body != null) {
            throw badRequest();
        }
        var result = service.end(scope(jwt, departmentId), membershipId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Lista episodios técnicos sin datos de contacto.
     *
     * @param page página solicitada desde uno
     * @param pageSize tamaño de la página
     * @param active filtro de actividad
     * @param eligible filtro de elegibilidad
     * @param jwt          sesión autenticada
     * @param departmentId departamento de la ruta
     * @return respuesta privada
     */
    @GetMapping(value = "/technicians", produces = "application/json;charset=UTF-8")
    public ResponseEntity<OffsetPage<TechnicianDTO>> technicians(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID departmentId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean eligible) {
        var result = service.technicians(scope(jwt, departmentId), page, pageSize, active, eligible);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /**
     * Los cuerpos de organización se validan de forma estricta, incluidos los campos desconocidos.
     *
     * @param request petición rechazada
     * @param ex error de deserialización o de validación del texto original
     * @return error de estructura sin contenido del cuerpo
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> invalidBody(HttpServletRequest request, HttpMessageNotReadableException ex) {
        if (ex.getMostSpecificCause() instanceof ApiException validation
                && validation.status() == HttpStatus.UNPROCESSABLE_CONTENT) {
            return ResponseEntity.status(validation.status()).cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problems.create(validation.status(), validation.code(), validation.getMessage(),
                            request.getRequestURI()));
        }
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problems.create(HttpStatus.BAD_REQUEST,
                        "INVALID_JSON", "Cuerpo JSON no admitido.", request.getRequestURI()));
    }

    /** Lee el identificador de episodio con la sintaxis UUID canónica. */
    private static UUID episode(JoinRequest request) {
        if (request.departmentMembershipId() == null) {
            return null;
        }
        try {
            return HttpRequestPolicy.parseUuid(request.departmentMembershipId());
        } catch (IllegalArgumentException ex) {
            throw badRequest();
        }
    }

    /** Crea el contexto con la versión de sesión firmada. */
    private static Scope scope(Jwt jwt, UUID department) {
        return new Scope(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), department);
    }

    /** Petición con parámetros o estructura no admitidos. */
    private static ApiException badRequest() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro o cuerpo no admitido.");
    }
}
