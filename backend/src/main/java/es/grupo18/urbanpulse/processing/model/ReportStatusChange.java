package es.grupo18.urbanpulse.processing.model;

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

import org.hibernate.annotations.UuidGenerator;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

/**
 * Historial de transiciones efectivas. No representa el alta; el servicio coordina el agregado.
 */
@Entity
@Table(name = "report_status_changes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportStatusChange {

    /** Identificador histórico UUIDv7. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Reporte al que pertenece el registro. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(nullable = false)
    private Report report;

    /** Estado anterior a la transición. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReportStatus fromStatus;

    /** Estado resultante distinto del anterior. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReportStatus toStatus;

    /** Actor real; nullable para procesos futuros de sistema. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by_user_id")
    private User changedBy;

    /** Motivo de la transición; el servicio determina cuándo es obligatorio. */
    @Column(length = 2000)
    private String reason;

    /**
     * Campo histórico opcional de V1; las transiciones de revisión actuales lo dejan nulo. La resolución corresponde al
     * expediente.
     */
    @Column(length = 5000)
    private String resolutionNotes;

    /** Instante UTC de la transición. */
    @Column(nullable = false)
    private Instant changedAt;

    /**
     * Registra datos ya autorizados por Tramitación; no modifica Report. Los textos opcionales conservan blancos y
     * formato; exigir motivos según transición corresponde al servicio de Tramitación.
     *
     * @param report          reporte existente
     * @param fromStatus      estado de revisión anterior
     * @param toStatus        estado posterior distinto
     * @param changedBy       actor, o null para un futuro proceso de sistema
     * @param reason          motivo opcional, máximo 2000 puntos Unicode
     * @param resolutionNotes campo histórico opcional de hasta 5000 puntos Unicode, nulo en las revisiones actuales
     * @param changedAt       instante de transición
     * @throws ApiException             texto no representable o demasiado largo (422)
     * @throws NullPointerException     referencia, estado o fecha obligatoria ausente
     * @throws IllegalArgumentException si la transición es ajena al ciclo de revisión
     */
    public ReportStatusChange(Report report, ReportStatus fromStatus, ReportStatus toStatus, User changedBy,
            String reason, String resolutionNotes, Instant changedAt) {
        this.report = Objects.requireNonNull(report);
        this.fromStatus = Objects.requireNonNull(fromStatus);
        this.toStatus = Objects.requireNonNull(toStatus);
        if (!fromStatus.allows(toStatus)) {
            throw new IllegalArgumentException("Transición estructural no válida.");
        }
        this.changedBy = changedBy;
        this.reason = BusinessText.optional(reason, 2000);
        this.resolutionNotes = BusinessText.optional(resolutionNotes, 5000);
        this.changedAt = Objects.requireNonNull(changedAt);
    }
}
