package es.grupo18.urbanpulse.audit.api;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import es.grupo18.urbanpulse.audit.dto.AuditAccessDTO;
import es.grupo18.urbanpulse.audit.service.AuditAccessService;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

/** Contrato interno restringido por identidad técnica además del Bearer original del usuario. */
@RestController
@RequestMapping("/internal/v1/audit-access")
public class AuditAccessController {
    private final AuditAccessService access;
    private final JdbcTemplate jdbc;
    public AuditAccessController(AuditAccessService access, JdbcTemplate jdbc) { this.access = access; this.jdbc = jdbc; }
    @GetMapping("/me")
    public ResponseEntity<AuditAccessDTO> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(access.me(
            DatabaseJwtAuthenticationConverter.subject(jwt), DatabaseJwtAuthenticationConverter.version(jwt)));
    }
    @GetMapping("/reports/{reportId}/history-context")
    public ResponseEntity<AuditAccessDTO> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(access.history(
            DatabaseJwtAuthenticationConverter.subject(jwt), DatabaseJwtAuthenticationConverter.version(jwt), reportId));
    }
    /** Comprueba proceso y base principal; solo la identidad técnica puede llamar a esta sonda. */
    @GetMapping("/health")
    public ResponseEntity<Void> health() {
        jdbc.queryForObject("SELECT 1", Integer.class);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
