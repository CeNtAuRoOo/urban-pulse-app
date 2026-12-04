package es.grupo18.urbanpulse.processing.service;

import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.repository.WorkHistoryRepository;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;

/** Cuenta y expediente autorizados dentro de la transacción de comentario o evidencia. */
@Component
public class MunicipalContext {
    private final IncidentAccess access;
    private final WorkHistoryRepository work;
    private final ReportRepository reports;

    /** Comparte el orden de bloqueo con asignación, baja de cuenta y reasociación. */
    MunicipalContext(IncidentAccess access, WorkHistoryRepository work, ReportRepository reports) {
        this.access = access;
        this.work = work;
        this.reports = reports;
    }

    /**
     * Datos actuales para decidir sobre el recurso subordinado.
     *
     * @param user        cuenta actual
     * @param parent      expediente autorizado
     * @param coordinates coordinación departamental vigente
     */
    public record View(User user, Incident parent, boolean coordinates) {
        /**
         * Comprueba si el historial municipal es visible.
         *
         * @return acceso por rol global o coordinación
         */
        public boolean readsHistory() {
            return IncidentAccess.isStaff(user) || coordinates;
        }

        /**
         * Determina quién puede retirar evidencia en calidad de supervisor.
         *
         * @return autoridad de administración o coordinación
         */
        public boolean supervises() {
            return user.globalRoles().contains(RoleCode.ADMIN) || coordinates;
        }
    }

    /**
     * Revalida el JWT y carga el padre después de cualquier espera.
     *
     * @param scope   sesión y expediente
     * @param writing reserva topología, cuenta y expediente para escritura
     * @return competencia vigente
     */
    public View open(Scope scope, boolean writing) {
        if (writing)
            work.shareOrganization();
        var user = access.account(scope.actor(), scope.token(), writing);
        var parent = access.visible(user, scope.incident(), writing);
        return new View(user, parent, access.coordinates(user, parent));
    }

    /**
     * Comprueba la incompatibilidad para actos de supervisión.
     *
     * @param scope actor y expediente bloqueados
     * @return existencia de interés propio activo
     */
    public boolean ownReport(Scope scope) {
        return reports.existsByIncident_IdAndReporter_IdAndStatusNot(scope.incident(), scope.actor(),
                ReportStatus.REJECTED);
    }
}
