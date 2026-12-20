package es.grupo18.urbanpulse.audit.service;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import es.grupo18.urbanpulse.audit.dto.*;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.repository.EventRepository;
import es.grupo18.urbanpulse.audit.security.AuthorizationService;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.shared.pagination.CursorPage;

/**
 * Consultas sin efectos externos. La revalidación delegada puede repetir una lectura y su proyección.
 */
@Service
public class QueryService {
    private final EventRepository events;
    private final AuthorizationService authorization;
    private final HistoryProjection projection;
    private final CursorCodec cursors;

    /**
     * Compone la lectura local con el control de acceso del dominio.
     *
     * @param events registro independiente de auditoría
     * @param authorization verificación delegada antes y después de leer
     * @param projection lista de campos comunicables en el historial
     * @param cursors protección de las continuaciones de auditoría
     */
    public QueryService(EventRepository events, AuthorizationService authorization, HistoryProjection projection,
            CursorCodec cursors) {
        this.events = events;
        this.authorization = authorization;
        this.projection = projection;
        this.cursors = cursors;
    }

    /**
     * Abre la continuación únicamente después de validar la autorización delegada actual.
     *
     * @param authentication sujeto de la consulta general
     * @param filter mismos predicados para todos los tramos del recorrido
     * @param cursor ancla opaca, ausente en la primera petición
     * @param size tamaño de página
     * @return registro autorizado del más reciente al más antiguo
     */
    public CursorPage<EventDTO> list(Authentication authentication, EventFilter filter, String cursor, int size) {
        return authorization.query(authentication, null, context -> {
            var window = cursors.open(cursor, size, "audit-events/occurredAt:desc,id:desc", context.userId(), filter);
            return events.list(filter, window);
        });
    }

    /**
     * Resuelve el hecho únicamente bajo permiso de auditoría general.
     *
     * @param authentication identidad delegada
     * @param id UUID del hecho
     * @return detalle del registro
     * @throws ApiException con 404 si no existe el evento solicitado bajo el permiso validado
     */
    public EventDTO detail(Authentication authentication, UUID id) {
        return authorization.query(authentication, null, context -> events.find(id).map(EventDTO::from)
            .orElseThrow(() -> new ApiException(404, "AUDIT_EVENT_NOT_FOUND", "Acontecimiento no encontrado.")));
    }
    /**
     * Consulta una ventana de hasta 31 fechas UTC, independiente del cursor del registro.
     *
     * @param authentication identidad delegada con permiso de auditoría general
     * @param filter fechas inclusivas y demás criterios opcionales
     * @return recuentos sobre todos los hechos que satisfacen el filtro
     */
    public StatisticsDTO statistics(Authentication authentication, EventFilter filter) {
        return authorization.query(authentication, null, context -> events.statistics(filter));
    }
    /**
     * Proyecta los hechos de un solo reporte según la asociación y visibilidad revalidadas.
     * Una nueva asociación o un cambio de visibilidad pueden invalidar una continuación anterior.
     *
     * @param authentication identidad delegada que puede consultar el reporte
     * @param reportId reporte solicitado
     * @param cursor continuación opaca o null para comenzar por el primer hecho
     * @param size número máximo de hechos de la página
     * @return historial funcional autorizado sin exponer el detalle interno
     */
    public CursorPage<HistoryEventDTO> history(Authentication authentication, UUID reportId, String cursor, int size) {
        return authorization.query(authentication, reportId, context -> {
            var report = context.history();
            var window = cursors.open(cursor, size, "reports/history/occurredAt:asc,id:asc", context.userId(),
                    reportId, report.incidentId(), report.associatedAt(), report.includeIncidentEvents(),
                    report.identifyReporter());
            return events.history(reportId, report.includeIncidentEvents() ? report.incidentId() : null,
                    report.associatedAt(), window).map(event -> projection.project(event, context));
        });
    }
}
