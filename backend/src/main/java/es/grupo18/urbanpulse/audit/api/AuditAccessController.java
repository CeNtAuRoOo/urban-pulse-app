package es.grupo18.urbanpulse.audit.api;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.slf4j.LoggerFactory;

import es.grupo18.urbanpulse.audit.dto.AuditAccessDTO;
import es.grupo18.urbanpulse.audit.service.AuditAccessService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

import tools.jackson.databind.json.JsonMapper;

/** Contrato interno restringido por identidad técnica además del Bearer original del usuario. */
@RestController
@RequestMapping("/internal/v1/audit-access")
public class AuditAccessController {
    // 1.000 claves UUID con 42 bytes de sintaxis por entrada y hasta 120 pares \\uXXXX por nombre.
    // 1.482.000 bytes dejan 90.864 para revisión, reportero, fechas, versiones y envoltura.
    static final int MAX_BYTES = 1_536 * 1_024;
    private final AuditAccessService access;
    private final JsonMapper mapper;
    private final JdbcTemplate jdbc;

    /**
     * Usa el mismo serializador para medir y enviar el contexto interno.
     *
     * @param access cálculo de autorización y visibilidad
     * @param jdbc   sonda de la base principal
     * @param mapper serializador HTTP de la aplicación
     */
    public AuditAccessController(AuditAccessService access, JdbcTemplate jdbc, JsonMapper mapper) {
        this.access = access;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /**
     * Permite resolver la capacidad general sin consultar un recurso concreto.
     *
     * @param jwt credencial delegada del usuario
     * @return identidad y permiso de auditoría sin historial
     */
    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> me(@AuthenticationPrincipal Jwt jwt) {
        return encode(access.me(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt)));
    }

    /**
     * Produce un contexto indivisible. Si supera el presupuesto, omite la respuesta completa.
     *
     * @param jwt      credencial delegada del usuario
     * @param reportId reporte cuya visibilidad se vuelve a evaluar
     * @return contexto completo, sin truncar los destinos ni el reportero visible
     */
    @GetMapping(value = "/reports/{reportId}/history-context", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId) {
        return encode(access.history(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), reportId));
    }

    /** Limita los bytes reales antes de iniciar la respuesta, sin serializar de nuevo. */
    private ResponseEntity<byte[]> encode(AuditAccessDTO context) {
        byte[] body = mapper.writeValueAsBytes(context);
        if (body.length > MAX_BYTES) {
            LoggerFactory.getLogger(AuditAccessController.class).atWarn().addKeyValue("event", "CONTEXT_BYTE_LIMIT")
                    .addKeyValue("bytes", body.length).log("El contexto supera el límite de bytes");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "Contexto demasiado extenso.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    /** {@return 204 si la base principal responde a la sonda técnica} */

    @GetMapping("/health")
    public ResponseEntity<Void> health() {
        jdbc.queryForObject("SELECT 1", Integer.class);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
