package es.grupo18.urbanpulse.incidents.api;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.service.IncidentDirectory;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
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
     * @param jwt             identidad validada con rol global
     * @param page            primera página 1
     * @param pageSize        tamaño por defecto 20
     * @param filters         selección común de fechas, prioridad, estado, orden, categoría y departamento
     * @param unassigned      sin departamento si es true o con departamento si es false
     * @param reviewComplete  exige revisión completa si es true
     * @param readyForRouting exige preparación para derivar si es true
     * @return página administrativa sin caché
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    @PreAuthorize("hasAuthority('EMAIL_VERIFIED') and hasAnyRole('OPERATOR','ADMIN')")
    public ResponseEntity<OffsetPage<IncidentDTO>> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @ModelAttribute IncidentDirectory.Filters filters, @RequestParam(required = false) Boolean unassigned,
            @RequestParam(required = false) Boolean reviewComplete,
            @RequestParam(required = false) Boolean readyForRouting) {
        return ok(service.directory(subject(jwt), version(jwt), page, pageSize,
                IncidentDirectory.global(filters, unassigned, reviewComplete, readyForRouting)));
    }

    /**
     * Bandeja exclusiva de departamentos actualmente coordinados.
     *
     * @param jwt      credencial de la cuenta verificada
     * @param page     página desde uno
     * @param pageSize tamaño de página
     * @param filters  selección dentro del ámbito del coordinador
     * @return expedientes y totales dentro de la coordinación vigente
     */
    @GetMapping(value = "/departmental", produces = "application/json;charset=UTF-8")
    public ResponseEntity<OffsetPage<IncidentDTO>> departmental(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @ModelAttribute IncidentDirectory.Filters filters) {
        return ok(
                service.directory(subject(jwt), version(jwt), page, pageSize, IncidentDirectory.coordinated(filters)));
    }

    /**
     * Devuelve el detalle actual, incluidos los datos vigentes de sus relaciones.
     *
     * @throws ApiException 404 indistinguible para un recurso ajeno o inexistente
     * @param jwt        solicitante
     * @param incidentId recurso
     * @return detalle operativo autorizado
     */
    @GetMapping(value = "/{incidentId}", produces = "application/json;charset=UTF-8")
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
}
