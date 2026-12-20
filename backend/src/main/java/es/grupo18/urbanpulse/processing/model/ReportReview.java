package es.grupo18.urbanpulse.processing.model;

import es.grupo18.urbanpulse.shared.validation.BusinessText;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.springframework.http.HttpStatus;

import org.hibernate.annotations.UuidGenerator;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;

/**
 * Registro histórico de revisión. ProcessingService coordina la decisión y su transición atómica.
 */
@Entity
@Table(name = "report_reviews")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportReview {

    /** Identificador histórico UUIDv7. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Reporte al que pertenece el registro. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(nullable = false)
    private Report report;

    /** Cuenta municipal que efectuó la revisión; solo visible internamente. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reviewed_by_user_id", nullable = false)
    private User reviewedBy;

    /** Decisión municipal inmutable. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReviewDecision decision;

    /** Motivo; obligatorio en rechazo/solicitud, ausente en VALIDATE nuevo. */
    @Column(length = 2000)
    private String reason;

    /** Instante UTC de la revisión. */
    @Column(nullable = false)
    private Instant reviewedAt;

    /**
     * Estado de revisión resultante, obligatorio e inmutable desde la decisión.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReportStatus resultingStatus;

    /**
     * Construye evidencia de revisión sin ejecutar reglas de tramitación.
     *
     * @param report     reporte revisado
     * @param reviewedBy responsable obligatorio
     * @param decision   decisión; REQUEST_INFORMATION resulta en AWAITING_INFORMATION
     * @param reason     motivo recortado de 3–2000 puntos Unicode; obligatorio en REJECT/REQUEST_INFORMATION, prohibido
     *                   en VALIDATE
     * @param reviewedAt instante UTC
     * @throws ApiException         si el motivo incumple las reglas (422)
     * @throws NullPointerException si falta una referencia, decisión o fecha obligatoria
     */
    public ReportReview(Report report, User reviewedBy, ReviewDecision decision, String reason, Instant reviewedAt) {
        this.report = Objects.requireNonNull(report);
        this.reviewedBy = Objects.requireNonNull(reviewedBy);
        this.decision = Objects.requireNonNull(decision);
        if (decision == ReviewDecision.VALIDATE && reason != null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "VALIDATE no admite motivo.");
        }
        this.resultingStatus = switch (decision) {
        case VALIDATE -> ReportStatus.VALIDATED;
        case REJECT -> ReportStatus.REJECTED;
        case REQUEST_INFORMATION -> ReportStatus.AWAITING_INFORMATION;
        };
        this.reason = decision == ReviewDecision.VALIDATE && reason == null ? null
                : BusinessText.required(reason, 3, 2000);
        this.reviewedAt = Objects.requireNonNull(reviewedAt);
    }
}
