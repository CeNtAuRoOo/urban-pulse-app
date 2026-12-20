package es.grupo18.urbanpulse.audit.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import org.slf4j.LoggerFactory;

import es.grupo18.urbanpulse.audit.dto.AuditAccessDTO;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.repository.DepartmentReferralRepository;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportAccess;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.RequestCorrelation;

/** Adaptador interno que reutiliza las decisiones vigentes de identidad y acceso al reporte. */
@Service
public class AuditAccessService {
    private final IncidentAccess accounts;
    private final ReportAccess reports;
    private final DepartmentReferralRepository referrals;

    /**
     * Resuelve identidad y acceso funcional con datos del dominio y sin consultar el registro histórico.
     *
     * @param accounts  comprobación de cuenta, credencial y ámbito municipal
     * @param reports   regla de acceso al reporte y visibilidad del informante
     * @param referrals consulta acotada de destinos de las derivaciones
     */
    public AuditAccessService(IncidentAccess accounts, ReportAccess reports, DepartmentReferralRepository referrals) {
        this.accounts = accounts;
        this.reports = reports;
        this.referrals = referrals;
    }

    /**
     * Lee una instantánea del permiso general de administración o auditoría.
     *
     * @param actor        sujeto que delega la lectura
     * @param tokenVersion versión acreditada por el JWT
     * @return identidad y decisión de lectura general, sin historial
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuditAccessDTO me(UUID actor, long tokenVersion) {
        User user = accounts.account(actor, tokenVersion, false);
        return new AuditAccessDTO(1, actor, canAudit(user), revision(user), null);
    }

    /**
     * Revalida la visibilidad del reporte antes de obtener los destinos desde su asociación. La coordinación y el
     * trabajo vigentes permiten leer reportes ajenos con identidad oculta.
     *
     * @param actor        sujeto de la lectura delegada
     * @param tokenVersion versión acreditada por el JWT
     * @param reportId     reporte solicitado
     * @return estado de autorización y datos mínimos para proyectar el historial
     * @throws ApiException si no se puede acceder al reporte o el contexto supera los mil destinos distintos
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuditAccessDTO history(UUID actor, long tokenVersion, UUID reportId) {
        User user = accounts.account(actor, tokenVersion, false);
        var report = reports.visible(user, reportId, false);
        var incident = report.getIncident();
        boolean identify = ReportAccess.canIdentifyReporter(user, report);
        boolean tracking = report.getStatus() == ReportStatus.VALIDATED;
        var names = new HashMap<UUID, String>();
        if (tracking)
            referrals.visibleLabels(incident.getId(), report.getAssociatedAt())
                    .forEach(label -> names.put(label.getId(), label.getName()));
        if (names.size() > 1_000) {
            LoggerFactory.getLogger(AuditAccessService.class).warn("event=CONTEXT_DESTINATION_LIMIT requestId={}",
                    RequestCorrelation.id());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "Contexto demasiado extenso.");
        }
        var context = new AuditAccessDTO.HistoryContext(report.getId(), incident.getId(), report.getAssociatedAt(),
                report.getStatus().name(), tracking, identify,
                identify ? UserSummaryDTO.from(report.getReporter()) : null, report.getVersion(), incident.getVersion(),
                java.util.Map.copyOf(names));
        return new AuditAccessDTO(1, actor, canAudit(user), revision(user), context);
    }

    private boolean canAudit(User user) {
        return user.globalRoles().contains(RoleCode.ADMIN) || user.globalRoles().contains(RoleCode.AUDITOR);
    }

    private String revision(User user) {
        String state = user.getId() + ":" + user.getTokenVersion() + ":"
                + user.globalRoles().stream().map(role -> role.name()).sorted().collect(Collectors.joining(","));
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(state.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible");
        }
    }
}
