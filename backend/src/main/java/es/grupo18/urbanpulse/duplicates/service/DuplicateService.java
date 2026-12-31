package es.grupo18.urbanpulse.duplicates.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.duplicates.dto.DuplicateCandidateDTO;
import es.grupo18.urbanpulse.duplicates.dto.ReassociationRequest;
import es.grupo18.urbanpulse.duplicates.repository.DuplicateCandidateRepository;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.DatabaseFailure;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/** Consulta explicable y confirmación humana sobre el vínculo efectivo del reporte. */
@Service
@RequiredArgsConstructor
public class DuplicateService {

    private final OperationMetrics metrics;
    private final IncidentAccess access;
    private final IncidentRepository incidents;
    private final ReportRepository reports;
    private final ReportService reportService;
    private final CategoryRepository categories;
    private final DuplicateCandidateRepository candidates;
    private final EntityManager entities;
    private final Clock clock;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    /**
     * Clasifica destinos de un reporte elegible con una instantánea coherente.
     *
     * @param actor identificador de la cuenta autenticada
     * @param token versión de seguridad observada en el JWT
     * @param id    reporte solicitado
     * @return hasta veinte incidencias únicas por puntuación y UUID
     * @throws ApiException si el origen perdió elegibilidad, falta competencia o expira el plazo de consulta
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
    public List<DuplicateCandidateDTO> candidates(UUID actor, long token, UUID id) {
        try {
            authorize(actor, token, false);
            Report report = reports.findById(id).orElseThrow(DuplicateService::missing);
            eligibleSource(report, report.getIncident());
            return metrics.measure("duplicate_candidates", () -> candidates.find(id));
        } catch (RuntimeException failure) {
            if (DatabaseFailure.classify(failure) != DatabaseFailure.TIMEOUT)
                throw failure;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DUPLICATE_QUERY_TIMEOUT",
                    "Consulta temporalmente no disponible.");
        }
    }

    /**
     * Reasocia atómicamente el reporte y archiva o elimina su expediente provisional.
     *
     * @param actor   identificador de la cuenta autenticada
     * @param token   versión de seguridad observada en el JWT
     * @param id      reporte solicitado
     * @param request origen observado, destino, versiones y clasificación condicional
     * @return detalle global del reporte en la asociación confirmada
     * @throws ApiException si el actor, las versiones o la situación de los expedientes impiden el traslado
     */
    @Transactional
    public ReportDTO associate(UUID actor, long token, UUID id, ReassociationRequest request) {
        authorize(actor, token, true);
        UUID original = reports.parentId(id).orElseThrow(DuplicateService::missing);
        UUID targetId = request.getIncidentId();
        if (targetId == null || request.getSourceIncidentId() == null)
            throw invalid("Se requieren origen y destino.");
        if (!original.equals(request.getSourceIncidentId()))
            throw conflict("REPORT_ASSOCIATION_CHANGED");
        List<UUID> keys = incidents.lockPair(original, targetId);
        if (!keys.contains(original))
            throw conflict("REPORT_ASSOCIATION_CHANGED");
        if (!keys.contains(targetId))
            throw missing();
        Report report = reports.lockById(id).orElseThrow(DuplicateService::missing);
        Incident source = report.getIncident();
        if (!original.equals(source.getId()))
            throw conflict("REPORT_ASSOCIATION_CHANGED");
        Incident target = incidents.findById(targetId).filter(i -> i.getMergedInto() == null)
                .orElseThrow(DuplicateService::missing);
        version(report.getVersion(), request.getExpectedReportVersion());
        version(source.getVersion(), request.getExpectedSourceIncidentVersion());
        version(target.getVersion(), request.getExpectedTargetIncidentVersion());
        if (original.equals(targetId))
            throw conflict("ALREADY_ASSOCIATED");
        eligibleSource(report, source);
        if (target.getStatus() == IncidentStatus.RESOLVED || target.getStatus() == IncidentStatus.CLOSED)
            throw conflict("TARGET_STATE");
        Instant at = BusinessTime.after(clock.instant(), report.getUpdatedAt(), report.getAssociatedAt(),
                incidents.latestWorkActivity(keys));
        boolean first = target.getStatus() == IncidentStatus.PENDING && report.getStatus() == ReportStatus.VALIDATED
                && target.getValidatedReportCount() == 0;
        Category current = target.getCategory();
        // Bloquea ambas categorías en orden estable antes de decidir si corresponde reclasificar.
        if (first) {
            java.util.stream.Stream.of(current == null ? null : current.getId(), request.getCategoryId())
                    .filter(java.util.Objects::nonNull).distinct()
                    .sorted(java.util.Comparator.comparing(key -> java.util.Objects.requireNonNull(key).toString()))
                    .forEach(key -> categories.findForUpdate(key).ifPresent(entities::refresh));
        }
        boolean needsCategory = first && (current == null || !current.isActive());
        if (request.isCategoryPresent() != needsCategory || needsCategory && request.getCategoryId() == null) {
            throw invalid("La categoría solo se suministra para el primer validado sin clasificación activa.");
        }
        if (needsCategory) {
            Category effective = categories.findById(request.getCategoryId())
                    .filter(category -> category != null && category.isActive())
                    .orElseThrow(() -> invalid("Categoría inactiva o inexistente."));
            target.classify(effective, at);
        } else
            target.touch(at);
        report.reassociate(target, at);
        entities.flush();
        boolean archived = incidents.needsArchive(original);
        if (archived)
            source.archiveInto(target, at);
        else
            incidents.delete(source);
        entities.flush();
        entities.refresh(target);
        recorder.record("REPORT_REASSOCIATED", "REPORT", id, actor, id, targetId, at,
                java.util.Map.of("originIncidentId", original.toString(), "destinationIncidentId", targetId.toString(),
                        "version", Long.toString(report.getVersion())));
        if (archived)
            recorder.record("INCIDENT_ARCHIVED", "INCIDENT", original, actor, null, original, at, java.util.Map
                    .of("destinationIncidentId", targetId.toString(), "version", Long.toString(source.getVersion())));
        CatalogChanges.classification(recorder, targetId, target.getVersion(), current == null ? null : current.getId(),
                target.getCategory() == null ? null : target.getCategory().getId(), actor, at);
        return reportService.get(actor, token, id);
    }

    /**
     * Revalida los roles globales antes de consultar o mover un reporte.
     *
     * @param actor   sujeto autenticado
     * @param version versión de seguridad del token
     * @param write   true para serializar el movimiento con una revocación
     * @throws ApiException cuando la cuenta carece de competencia global
     */
    private void authorize(UUID actor, long version, boolean write) {
        if (!IncidentAccess.isStaff(access.account(actor, version, write))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Se requiere personal global.");
        }
    }

    /**
     * Comprueba que el único miembro pueda abandonar su expediente provisional.
     *
     * @param report reporte observado o bloqueado
     * @param source origen actual del reporte
     * @throws ApiException 409 para un origen archivado, no pendiente, compartido o un reporte rechazado
     */
    private static void eligibleSource(Report report, Incident source) {
        if (report.getStatus() == ReportStatus.REJECTED || source.getMergedInto() != null
                || source.getStatus() != IncidentStatus.PENDING || source.getReportCount() != 1)
            throw conflict("SOURCE_NOT_ELIGIBLE");
    }

    /**
     * Valida la precondición antes de cambiar la asociación.
     *
     * @param actual   versión persistida bajo bloqueo
     * @param expected versión que observó el cliente
     * @throws ApiException 422 por versión inválida o 409 si ha cambiado
     */
    private static void version(long actual, Long expected) {
        if (expected == null || expected < 0)
            throw invalid("La versión debe ser un entero no negativo.");
        if (expected != actual)
            throw conflict("ASSOCIATION_VERSION_MISMATCH");
    }

    /**
     * Identifica la precondición de negocio que impide el traslado.
     *
     * @param code código estable del conflicto
     * @return respuesta 409 sin datos del expediente
     */
    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code, "La asociación no cumple las precondiciones.");
    }

    /**
     * Comunica una variante de solicitud no admitida.
     *
     * @param message explicación pública del dato inválido
     * @return respuesta de validación 422
     */
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", message);
    }

    /**
     * Oculta la diferencia entre un expediente inexistente y uno absorbido.
     *
     * @return respuesta 404 del recurso
     */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Recurso no encontrado.");
    }
}
