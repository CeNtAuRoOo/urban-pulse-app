package es.grupo18.urbanpulse.audit.api;

import java.time.Instant;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import es.grupo18.urbanpulse.audit.dto.*;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.service.QueryService;

@RestController
@RequestMapping("/api/v1")
public class AuditController {
    private final QueryService queries;
    public AuditController(QueryService queries) { this.queries = queries; }
    @GetMapping("/audit-events")
    public ResponseEntity<PageDTO<EventDTO>> list(Authentication authentication,
            @RequestParam(required = false) Instant fromDate, @RequestParam(required = false) Instant toDate,
            @RequestParam(required = false) String actorId, @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType, @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String reportId, @RequestParam(required = false) String incidentId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return response(queries.list(authentication, new EventFilter(fromDate, toDate, uuid(actorId), action, resourceType, resourceId, uuid(reportId), uuid(incidentId)), page, pageSize));
    }
    @GetMapping("/audit-events/{eventId}")
    public ResponseEntity<EventDTO> detail(Authentication authentication, @PathVariable String eventId) {
        return response(queries.detail(authentication, uuid(eventId)));
    }
    @GetMapping("/audit-statistics")
    public ResponseEntity<StatisticsDTO> statistics(Authentication authentication,
            @RequestParam(required = false) Instant fromDate, @RequestParam(required = false) Instant toDate,
            @RequestParam(required = false) String actorId, @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType, @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String reportId, @RequestParam(required = false) String incidentId) {
        return response(queries.statistics(authentication, new EventFilter(fromDate, toDate, uuid(actorId), action, resourceType, resourceId, uuid(reportId), uuid(incidentId))));
    }
    @GetMapping("/reports/{reportId}/history")
    public ResponseEntity<PageDTO<HistoryEventDTO>> history(Authentication authentication, @PathVariable String reportId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return response(queries.history(authentication, uuid(reportId), page, pageSize));
    }
    /** UUID canónico; la conversión automática de Java también acepta formas abreviadas. */
    private static UUID uuid(String value) {
        if (value == null) return null;
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw ApiException.badRequest();
            return id;
        } catch (IllegalArgumentException ex) { throw ApiException.badRequest(); }
    }
    private static <T> ResponseEntity<T> response(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
}
