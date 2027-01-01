package es.grupo18.urbanpulse.incidents.api;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.incidents.dto.IncidentDTO;
import es.grupo18.urbanpulse.incidents.dto.StatisticsDTO;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.incidents.service.OperationalFilters;
import es.grupo18.urbanpulse.incidents.service.StatisticsService;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;

/** Lecturas del panel municipal. Las bandejas mantienen sus propios ámbitos y filtros. */
@RestController
@RequestMapping(value = "/api/v1/analytics", produces = "application/json;charset=UTF-8")
@PreAuthorize("hasAuthority('EMAIL_VERIFIED')")
@RequiredArgsConstructor
public class AnalyticsController {
    private final StatisticsService statistics;
    private final IncidentService incidents;

    /**
     * Devuelve indicadores de la selección completa, sin limitarla al área del mapa.
     *
     * @param jwt     credencial presentada
     * @param filters filtros del expediente
     * @return distribuciones y tiempos del conjunto autorizado
     */
    @GetMapping("/statistics")
    public ResponseEntity<StatisticsDTO> statistics(@AuthenticationPrincipal Jwt jwt,
            @ModelAttribute OperationalFilters filters) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(statistics.read(subject(jwt), version(jwt), filters));
    }

    /**
     * Devuelve una página de la misma selección operativa que los indicadores.
     *
     * @param jwt      credencial presentada
     * @param filters  selección del panel
     * @param page     página desde uno
     * @param pageSize tamaño hasta cien
     * @param sort     orden de prioridad opcional
     * @return página con los mismos permisos que el detalle
     */
    @GetMapping("/incidents")
    public ResponseEntity<OffsetPage<IncidentDTO>> dashboard(@AuthenticationPrincipal Jwt jwt,
            @ModelAttribute OperationalFilters filters, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) String sort) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(incidents.dashboard(subject(jwt), version(jwt), page, pageSize, filters, sort));
    }
}
