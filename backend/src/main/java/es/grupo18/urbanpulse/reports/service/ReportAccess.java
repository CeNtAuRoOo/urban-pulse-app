package es.grupo18.urbanpulse.reports.service;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Autoriza la lectura del reporte y coordina sus bloqueos de escritura. Los llamadores deben mantener una transacción
 * durante el uso de las entidades.
 */
@Component
public class ReportAccess {

    private final ReportRepository reports;
    private final IncidentRepository incidents;

    /**
     * Coordina la autorización con el bloqueo del expediente y de su reporte.
     *
     * @param reports   persistencia y bloqueo de reportes
     * @param incidents expedientes y bloqueo del padre
     */
    public ReportAccess(ReportRepository reports, IncidentRepository incidents) {
        this.reports = reports;
        this.incidents = incidents;
    }

    /**
     * Autoriza al titular y al personal global. Para los reportes validados admite también la lectura por coordinación
     * o ejecución vigente.
     *
     * @param actor cuenta revalidada
     * @param id    reporte solicitado
     * @param lock  bloquea primero el expediente y luego el reporte y comprueba la asociación bajo bloqueo
     * @return reporte visible
     * @throws ApiException 404 por falta de visibilidad, 403 por escritura departamental o 409 por cambio de padre
     */
    public Report visible(User actor, UUID id, boolean lock) {
        if (id == null)
            throw notFound();
        Report report;
        if (lock) {
            UUID parent = reports.parentId(id).orElseThrow(ReportAccess::notFound);
            if (incidents.lockParentKey(parent).isEmpty()) {
                // El origen provisional se pudo eliminar mientras se esperaba su bloqueo.
                visible(actor, id, false);
                throw associationChanged();
            }
            report = reports.lockById(id).orElseThrow(ReportAccess::notFound);
            if (!parent.equals(report.getIncident().getId())) {
                visible(actor, id, false);
                throw associationChanged();
            }
        } else {
            report = reports.findById(id).orElseThrow(ReportAccess::notFound);
        }
        if (!canIdentifyReporter(actor, report)) {
            var department = report.getIncident().getAssignedDepartment();
            if (report.getStatus() != ReportStatus.VALIDATED || department == null
                    || !(incidents.coordinates(actor.getId(), department.getId())
                            || incidents.executes(actor.getId(), report.getIncident().getId()))) {
                throw notFound();
            }
            if (lock) {
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "El permiso departamental es de lectura.");
            }
        }
        return report;
    }

    /**
     * Señala el cambio de padre durante la adquisición de los bloqueos.
     *
     * @return conflicto que exige releer el reporte
     */
    private static ApiException associationChanged() {
        return new ApiException(HttpStatus.CONFLICT, "REPORT_ASSOCIATION_CHANGED", "La asociación ha cambiado.");
    }

    /**
     * Comprueba el ámbito que permite conocer la identidad real del titular.
     *
     * @param user   cuenta revalidada
     * @param report reporte autorizado
     * @return true para el titular y para el personal con acceso global
     */
    public static boolean canIdentifyReporter(User user, Report report) {
        return IncidentAccess.isStaff(user) || user.getId().equals(report.getReporter().getId());
    }

    /**
     * Resuelve la identidad que puede proyectarse en las evidencias.
     *
     * @param user cuenta revalidada
     * @param id   reporte solicitado
     * @return identidad del titular o null para la lectura departamental ajena
     */
    public UUID visibleReporter(User user, UUID id) {
        Report report = visible(user, id, false);
        return canIdentifyReporter(user, report) ? report.getReporter().getId() : null;
    }

    /**
     * Oculta existencia y falta de permisos mediante el mismo error.
     *
     * @return error público sin revelar la existencia del recurso
     */
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "Reporte no encontrado.");
    }
}
