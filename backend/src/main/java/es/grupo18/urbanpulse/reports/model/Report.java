package es.grupo18.urbanpulse.reports.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.springframework.http.HttpStatus;

import org.hibernate.annotations.UuidGenerator;

import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * Reporte con titular inmutable, corrección limitada a REPORTED y versión optimista. Las fechas del núcleo se truncan a
 * microsegundos antes de persistir para que POST/PATCH y la lectura PostgreSQL representen los mismos instantes.
 */
@Entity
@Table(name = "reports")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Report {

    /** Identidad individual estable, también después de la reasociación. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Titular original del reporte, inmutable desde el alta. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_user_id", nullable = false, updatable = false)
    private User reporter;

    /** Expediente operativo al que pertenece actualmente este reporte. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_id", nullable = false)
    private Incident incident;

    /** Comienzo de la asociación actual y límite inferior del historial operativo compartido. */
    @Column(nullable = false)
    private Instant associatedAt;

    /** Título privado aportado por el informante. */
    @Column(nullable = false, length = 150)
    private String title;

    /** Relato individual sujeto a revisión. */
    @Column(nullable = false, length = 5000)
    private String description;

    /** Observación individual corregible mientras el reporte está en REPORTED. */
    @Embedded
    private Location location;

    /** Estado de revisión del reporte, independiente del ciclo municipal. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReportStatus status;

    /** Instante UTC de alta, inmutable. */
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** Última modificación de contenido, estado o asociación a precisión SQL. */
    @Column(nullable = false)
    private Instant updatedAt;

    /** Revisión optimista de la fila del reporte; las fotografías tienen su propio ciclo. */
    @Version
    @Column(nullable = false)
    private long version;

    /**
     * Construye un reporte; no crea revisión, prioridad ni transición inicial.
     *
     * @param reporter    titular autenticado
     * @param title       título que se normaliza y valida
     * @param description descripción que se normaliza y valida
     * @param incident    expediente operativo creado en la misma transacción
     * @param location    posición validada
     * @param now         instante UTC del registro
     */
    public Report(User reporter, String title, String description, Incident incident, Location location, Instant now) {
        this.reporter = Objects.requireNonNull(reporter);
        this.title = normalizeText(title, 5, 150);
        this.description = normalizeText(description, 10, 5000);
        this.incident = Objects.requireNonNull(incident);
        this.location = Objects.requireNonNull(location);
        this.status = ReportStatus.REPORTED;
        this.createdAt = Objects.requireNonNull(now).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
        this.associatedAt = this.createdAt;
    }

    /**
     * Corrige los valores efectivos; el servicio ya resolvió campos omitidos y permisos.
     *
     * @param title       título efectivo
     * @param description descripción efectiva
     * @param location    posición completa efectiva
     * @param now         instante de la modificación
     * @return true solo si cambió algún valor; un no-op no altera fecha ni versión
     * @throws ApiException si el estado no permite corregir (409) o el texto es inválido (422)
     */
    public boolean correct(String title, String description, Location location, Instant now) {
        if (status != ReportStatus.REPORTED) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_REPORTED",
                    "Solo se pueden corregir reportes iniciales.");
        }
        String nextTitle = normalizeText(title, 5, 150);
        String nextDescription = normalizeText(description, 10, 5000);
        Objects.requireNonNull(location);
        if (this.title.equals(nextTitle) && this.description.equals(nextDescription)
                && this.location.equals(location)) {
            return false;
        }
        this.title = nextTitle;
        this.description = nextDescription;
        this.location = location;
        touch(now);
        return true;
    }

    /**
     * Aplica una transición autorizada por Tramitación sin alterar el reporte.
     *
     * @param target destino de esta fase
     * @param now    instante de la operación
     * @throws ApiException si la transición no está permitida
     */
    public void transition(ReportStatus target, Instant now) {
        if (!status.allows(target)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_REPORT_STATE", "Transición no permitida.");
        }
        status = target;
        touch(now);
    }

    /**
     * Actualiza la fecha sin retroceder respecto a la última modificación.
     *
     * @param now instante UTC de negocio
     */
    private void touch(Instant now) {
        updatedAt = BusinessTime.after(now, updatedAt, associatedAt);
    }

    /**
     * Aplica trim de Java y cuenta puntos Unicode; conserva formato interior y acentos. Rechaza NUL y sustitutos
     * aislados, que PostgreSQL UTF-8 no puede representar.
     *
     * @param value texto recibido
     * @param min   mínimo normalizado
     * @param max   máximo normalizado
     * @return texto normalizado
     * @throws ApiException ante texto nulo, blanco o fuera de límites (422)
     */
    public static String normalizeText(String value, int min, int max) {
        String text = value == null ? "" : value.trim();
        int length = text.codePointCount(0, text.length());
        if (text.isBlank() || length < min || length > max
                || text.codePoints().anyMatch(c -> c == 0 || (c >= 0xD800 && c <= 0xDFFF))) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR",
                    "Texto fuera de los límites admitidos.");
        }
        return text;
    }

    /**
     * Traslada el reporte bajo los bloqueos de ambos expedientes y del reporte.
     * Conserva contenido y revisión, y fecha la nueva asociación en la misma modificación.
     * @param target expediente operativo de destino autorizado
     * @param at instante común de la operación
     */
    public void reassociate(Incident target, Instant at) {
        incident = Objects.requireNonNull(target);
        touch(at);
        associatedAt = updatedAt;
    }

}
