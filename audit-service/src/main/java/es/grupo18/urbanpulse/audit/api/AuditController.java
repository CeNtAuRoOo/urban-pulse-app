package es.grupo18.urbanpulse.audit.api;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.audit.dto.EventDTO;
import es.grupo18.urbanpulse.audit.dto.EventFilter;
import es.grupo18.urbanpulse.audit.dto.HistoryEventDTO;
import es.grupo18.urbanpulse.audit.dto.StatisticsDTO;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.service.QueryService;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;

/**
 * Lectura del registro de auditoría y del historial funcional con autorización delegada.
 */
@RestController
@RequestMapping("/api/v1")
public class AuditController {
    private final QueryService queries;

    /**
     * Mantiene el control de visibilidad en el servicio de consultas.
     *
     * @param queries operaciones revalidadas contra el dominio
     */
    public AuditController(QueryService queries) {
        this.queries = queries;
    }

    /**
     * Consulta el registro general en orden descendente de fecha e identificador.
     *
     * @param authentication identidad delegada con permiso general
     * @param fromDate       primer instante incluido, opcional
     * @param toDate         último instante incluido, opcional
     * @param actorId        usuario responsable, opcional
     * @param action         acción exacta, opcional
     * @param resourceType   tipo de recurso, opcional
     * @param resourceId     referencia textual, opcional
     * @param reportId       reporte asociado, opcional
     * @param incidentId     expediente asociado, opcional
     * @param cursor         continuación de la misma consulta o null al inicio
     * @param pageSize       tamaño de 1 a 100
     * @return página del registro, sin almacenamiento en cachés
     */
    @GetMapping(value = "/audit-events", produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<EventDTO>> list(Authentication authentication,
            @RequestParam(required = false) Instant fromDate, @RequestParam(required = false) Instant toDate,
            @RequestParam(required = false) String actorId, @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType, @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String reportId, @RequestParam(required = false) String incidentId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int pageSize) {
        return response(queries.list(authentication, new EventFilter(fromDate, toDate, uuid(actorId), action,
                resourceType, resourceId, uuid(reportId), uuid(incidentId)), cursor, pageSize));
    }

    /**
     * Consulta un único hecho con las referencias históricas del emisor.
     *
     * @param authentication identidad delegada con permiso general
     * @param eventId        UUID del evento solicitado
     * @return detalle de auditoría sin almacenamiento en cachés
     */
    @GetMapping(value = "/audit-events/{eventId}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<EventDTO> detail(Authentication authentication, @PathVariable String eventId) {
        return response(queries.detail(authentication, uuid(eventId)));
    }

    /**
     * Agrupa los hechos de hasta 31 fechas de calendario UTC.
     *
     * @param authentication identidad delegada con permiso general
     * @param fromDate       primer instante incluido
     * @param toDate         último instante incluido
     * @param actorId        usuario responsable, opcional
     * @param action         acción exacta, opcional
     * @param resourceType   tipo de recurso, opcional
     * @param resourceId     referencia textual, opcional
     * @param reportId       reporte asociado, opcional
     * @param incidentId     expediente asociado, opcional
     * @return agregados de todo el filtro con ambos límites originales
     */
    @GetMapping(value = "/audit-statistics", produces = "application/json;charset=UTF-8")
    public ResponseEntity<StatisticsDTO> statistics(Authentication authentication, @RequestParam Instant fromDate,
            @RequestParam Instant toDate, @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String action, @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId, @RequestParam(required = false) String reportId,
            @RequestParam(required = false) String incidentId) {
        return response(queries.statistics(authentication, new EventFilter(fromDate, toDate, uuid(actorId), action,
                resourceType, resourceId, uuid(reportId), uuid(incidentId))));
    }

    /**
     * Consulta los hechos visibles de un reporte en orden ascendente de fecha e identificador.
     *
     * @param authentication autorización funcional delegada de esta petición
     * @param reportId       UUID del reporte solicitado
     * @param cursor         continuación del mismo ámbito o null al inicio
     * @param pageSize       tamaño de 1 a 100
     * @return página funcional sin los campos internos del registro general
     */
    @GetMapping(value = "/reports/{reportId}/history", produces = "application/json;charset=UTF-8")
    public ResponseEntity<CursorPage<HistoryEventDTO>> history(Authentication authentication,
            @PathVariable String reportId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int pageSize) {
        return response(queries.history(authentication, uuid(reportId), cursor, pageSize));
    }

    /** UUID canónico; la conversión automática de Java también acepta formas abreviadas. */
    private static UUID uuid(String value) {
        if (value == null)
            return null;
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value))
                throw ApiException.badRequest();
            return id;
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest();
        }
    }

    private static <T> ResponseEntity<T> response(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
