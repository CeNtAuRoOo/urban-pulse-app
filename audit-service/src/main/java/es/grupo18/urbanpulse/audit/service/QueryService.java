package es.grupo18.urbanpulse.audit.service;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import es.grupo18.urbanpulse.audit.dto.*;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.repository.EventRepository;
import es.grupo18.urbanpulse.audit.security.AuthorizationService;

@Service
public class QueryService {
    private final EventRepository events;
    private final AuthorizationService authorization;
    private final HistoryProjection projection;
    public QueryService(EventRepository events, AuthorizationService authorization, HistoryProjection projection) {
        this.events = events; this.authorization = authorization; this.projection = projection;
    }
    public PageDTO<EventDTO> list(Authentication authentication, EventFilter filter, int page, int size) {
        return authorization.query(authentication, null, context -> events.list(filter, page, size));
    }
    public EventDTO detail(Authentication authentication, UUID id) {
        return authorization.query(authentication, null, context -> events.find(id).map(EventDTO::from)
            .orElseThrow(() -> new ApiException(404, "AUDIT_EVENT_NOT_FOUND", "Acontecimiento no encontrado.")));
    }
    public StatisticsDTO statistics(Authentication authentication, EventFilter filter) {
        return authorization.query(authentication, null, context -> events.statistics(filter));
    }
    public PageDTO<HistoryEventDTO> history(Authentication authentication, UUID reportId, int page, int size) {
        return authorization.query(authentication, reportId, context -> {
            var report = context.history();
            var found = events.history(reportId, report.includeIncidentEvents() ? report.incidentId() : null,
                report.associatedAt(), page, size);
            return new PageDTO<>(found.data().stream().map(e -> projection.project(e, context)).toList(), found.pagination());
        });
    }
}
