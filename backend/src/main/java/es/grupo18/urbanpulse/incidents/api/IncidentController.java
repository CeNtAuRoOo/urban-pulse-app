package es.grupo18.urbanpulse.incidents.api;

import java.time.Instant;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.dto.IncidentPageDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

/** Consulta de expedientes operativos y bandejas global y departamental. */
@RestController
@RequestMapping("/api/v1/incidents")
@PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
@RequiredArgsConstructor
public class IncidentController {

    private final IncidentService service;

    /**
     * Consulta administrativa con filtros inclusivos, sin aceptar filtros futuros.
     *
     * @throws ApiException 400 por paginación/filtros inválidos o 403 sin rol global
     * @param jwt          identidad validada con rol global
     * @param page         primera página 1
     * @param pageSize     tamaño por defecto 20
     * @param status       filtro opcional
     * @param categoryId   filtro opcional
     * @param createdFrom  inicio inclusivo UTC
     * @param createdTo    fin inclusivo UTC
     * @param priority     nivel exacto opcional
     * @param sort         solo priority,asc o priority,desc
     * @param departmentId unidad responsable opcional
     * @param parameters   claves para rechazar filtros aún no implementados
     * @return página administrativa sin caché
     */
    @GetMapping
    @PreAuthorize("hasAuthority('EMAIL_VERIFIED') and hasAnyRole('OPERATOR','ADMIN')")
    public ResponseEntity<IncidentPageDTO> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) IncidentStatus status, @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) Instant createdFrom, @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) IncidentPriority priority, @RequestParam(required = false) String sort,
            @RequestParam(required = false) UUID departmentId, @RequestParam Map<String, String> parameters) {
        allowed(parameters, Set.of("page", "pageSize", "status", "categoryId", "createdFrom", "createdTo", "priority",
                "sort", "departmentId", "unassigned", "readyForRouting", "reviewComplete"));
        return ok(service.directory(subject(jwt), version(jwt), page, pageSize, status, categoryId, createdFrom,
                createdTo, priority, sort, false, departmentId, flag(parameters, "unassigned"),
                Boolean.TRUE.equals(flag(parameters, "reviewComplete")),
                Boolean.TRUE.equals(flag(parameters, "readyForRouting"))));
    }

    /**
     * Bandeja exclusiva de departamentos actualmente coordinados.
     *
     * @param jwt          credencial de la cuenta verificada
     * @param page         página desde uno
     * @param pageSize     tamaño de página
     * @param status       estado operativo opcional
     * @param categoryId   categoría opcional
     * @param createdFrom  inicio inclusivo UTC
     * @param createdTo    fin inclusivo UTC
     * @param priority     prioridad exacta opcional
     * @param sort         orden solicitado
     * @param departmentId departamento objetivo opcional
     * @param parameters   parámetros originales para rechazar filtros desconocidos
     * @return expedientes y totales dentro de la coordinación vigente
     */
    @GetMapping("/departmental")
    public ResponseEntity<IncidentPageDTO> departmental(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) IncidentStatus status, @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) Instant createdFrom, @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) IncidentPriority priority, @RequestParam(required = false) String sort,
            @RequestParam(required = false) UUID departmentId, @RequestParam Map<String, String> parameters) {
        allowed(parameters, Set.of("page", "pageSize", "status", "categoryId", "createdFrom", "createdTo", "priority",
                "sort", "departmentId"));
        return ok(service.directory(subject(jwt), version(jwt), page, pageSize, status, categoryId, createdFrom,
                createdTo, priority, sort, true, departmentId, null, false, false));
    }

    /** Acepta únicamente los literales booleanos del contrato. */
    private static Boolean flag(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null)
            return null;
        if ("true".equals(value))
            return true;
        if ("false".equals(value))
            return false;
        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Valor booleano no válido.");
    }

    /**
     * Devuelve el detalle actual, incluidos los datos vigentes de sus relaciones.
     *
     * @throws ApiException 404 indistinguible para un recurso ajeno o inexistente
     * @param jwt        solicitante
     * @param incidentId recurso
     * @return detalle operativo autorizado
     */
    @GetMapping("/{incidentId}")
    public ResponseEntity<IncidentDTO> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID incidentId) {
        return ok(service.get(subject(jwt), version(jwt), incidentId));
    }

    /** @return sujeto desde el conversor JWT compartido */
    private static UUID subject(Jwt jwt) {
        return DatabaseJwtAuthenticationConverter.subject(jwt);
    }

    /** @return versión de seguridad, distinta de Incident.version */
    private static long version(Jwt jwt) {
        return DatabaseJwtAuthenticationConverter.version(jwt);
    }

    /** @return respuesta privada que no debe almacenarse */
    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    /**
     * Rechaza filtros futuros y userId arbitrario en vez de aparentar que se aplicaron.
     *
     * @param parameters parámetros recibidos
     * @param allowed    nombres admitidos por esta ruta
     * @throws ApiException 400 si hay una clave no admitida
     */
    private static void allowed(Map<String, String> parameters, Set<String> allowed) {
        if (!allowed.containsAll(parameters.keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
        }
    }
}
