package es.grupo18.urbanpulse.duplicates.api;

import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.subject;
import static es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter.version;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.duplicates.dto.DuplicateCandidateDTO;
import es.grupo18.urbanpulse.duplicates.dto.ReassociationRequest;
import es.grupo18.urbanpulse.duplicates.service.DuplicateService;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;

import lombok.RequiredArgsConstructor;

/** Operaciones municipales sobre duplicados con control de seguridad en el servicio. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('EMAIL_VERIFIED') and hasAnyRole('OPERATOR','ADMIN')")
@RequestMapping("/api/v1/reports/{reportId}")
public class DuplicateController {
    private final DuplicateService service;

    /**
     * Consulta candidatos con la identidad del token vigente.
     *
     * @param jwt      credencial de la sesión
     * @param reportId reporte cuyo origen se evalúa
     * @return sugerencias de consulta privada
     */
    @GetMapping(value = "/duplicate-candidates", produces = "application/json;charset=UTF-8")
    public ResponseEntity<List<DuplicateCandidateDTO>> candidates(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reportId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.candidates(subject(jwt), version(jwt), reportId));
    }

    /**
     * Confirma una asociación decidida por el personal municipal.
     *
     * @param jwt      credencial de la sesión
     * @param reportId reporte que cambia de expediente
     * @param request  decisión con las versiones observadas
     * @return reporte actualizado. El validador fuerte se obtiene en el GET del reporte
     */
    @PutMapping(value = "/incident", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<ReportDTO> associate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestBody ReassociationRequest request) {
        ReportDTO report = service.associate(subject(jwt), version(jwt), reportId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(report);
    }
}
