package es.grupo18.urbanpulse.audit.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import es.grupo18.urbanpulse.audit.dto.AuditAccessDTO;
import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.processing.repository.DepartmentReferralRepository;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportAccess;

/** Adaptador interno que reutiliza las decisiones vigentes de identidad y acceso al reporte. */
@Service
public class AuditAccessService {
    private final IncidentAccess accounts;
    private final ReportAccess reports;
    private final DepartmentReferralRepository referrals;
    public AuditAccessService(IncidentAccess accounts, ReportAccess reports, DepartmentReferralRepository referrals) {
        this.accounts = accounts; this.reports = reports; this.referrals = referrals;
    }

    /** Instantánea local de cuenta y capacidad general; AUDITOR sigue pendiente en identidad. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuditAccessDTO me(UUID actor, long tokenVersion) {
        User user = accounts.account(actor, tokenVersion, false);
        return new AuditAccessDTO(1, actor, canAudit(user), revision(user), null);
    }

    /** Autoriza mediante ReportAccess; una lectura departamental ajena nunca recibe la identidad del titular. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuditAccessDTO history(UUID actor, long tokenVersion, UUID reportId) {
        User user = accounts.account(actor, tokenVersion, false);
        var report = reports.visible(user, reportId, false);
        var incident = report.getIncident();
        boolean identify = ReportAccess.canIdentifyReporter(user, report);
        boolean tracking = report.getStatus() == ReportStatus.VALIDATED;
        var names = new HashMap<UUID, String>();
        if (tracking) referrals.visibleLabels(incident.getId(), report.getAssociatedAt())
            .forEach(label -> names.put(label.getId(), label.getName()));
        if (names.size() > 1000) throw new es.grupo18.urbanpulse.shared.error.ApiException(
            org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Contexto demasiado extenso.");
        var context = new AuditAccessDTO.HistoryContext(report.getId(), incident.getId(), report.getAssociatedAt(),
            report.getStatus().name(), tracking, identify, identify ? UserSummaryDTO.from(report.getReporter()) : null,
            report.getVersion(), incident.getVersion(), java.util.Map.copyOf(names));
        return new AuditAccessDTO(1, actor, canAudit(user), revision(user), context);
    }

    private boolean canAudit(User user) {
        // No añade el rol al catálogo ni a su gestión. Soporta su nombre cuando la segunda entrega lo incorpore.
        return user.globalRoles().stream().anyMatch(role -> role.name().equals("ADMIN") || role.name().equals("AUDITOR"));
    }
    private String revision(User user) {
        String state = user.getId() + ":" + user.getTokenVersion() + ":" + user.globalRoles().stream()
            .map(Enum::name).sorted().collect(Collectors.joining(","));
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(state.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 no disponible"); }
    }
}
