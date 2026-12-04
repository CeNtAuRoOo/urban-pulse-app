package es.grupo18.urbanpulse.incidents.model;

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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.springframework.http.HttpStatus;

import org.hibernate.annotations.UuidGenerator;

import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * Expediente operativo con ubicación propia y versión independiente de sus reportes. Las fechas del núcleo se truncan a
 * microsegundos antes de persistir para que POST/PATCH y la lectura PostgreSQL representen los mismos instantes.
 */
@Entity
@Table(name = "incidents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Incident {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY)
    private Department assignedDepartment;

    @Embedded
    private Location location;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private IncidentPriority priority;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant resolvedAt;
    private Instant closedAt;

    /**
     * Aplica una transición de trabajo bajo bloqueo. La aceptación y la reasignación sin cambio de estado solo avanzan
     * la versión y el instante del agregado.
     *
     * @param next estado autorizado por la operación
     * @param at   instante compartido con los hechos de trabajo
     */
    public void work(IncidentStatus next, Instant at) {
        boolean allowed = switch (status) {
        case ASSIGNED_TO_DEPARTMENT -> next == IncidentStatus.WORK_ASSIGNED;
        case WORK_ASSIGNED -> next == IncidentStatus.WORK_ASSIGNED || next == IncidentStatus.IN_PROGRESS
                || next == IncidentStatus.ASSIGNED_TO_DEPARTMENT;
        case IN_PROGRESS -> next == IncidentStatus.RESOLVED || next == IncidentStatus.WORK_ASSIGNED
                || next == IncidentStatus.ASSIGNED_TO_DEPARTMENT;
        case RESOLVED -> next == IncidentStatus.CLOSED || next == IncidentStatus.ASSIGNED_TO_DEPARTMENT;
        default -> false;
        };
        if (!allowed || !at.isAfter(updatedAt))
            throw new ApiException(HttpStatus.CONFLICT, "WORK_STATE", "Transición de trabajo incompatible.");
        status = next;
        updatedAt = at;
        if (next == IncidentStatus.RESOLVED)
            resolvedAt = at;
        if (next == IncidentStatus.ASSIGNED_TO_DEPARTMENT)
            resolvedAt = null;
        if (next == IncidentStatus.CLOSED)
            closedAt = at;
    }

    @Version
    @Column(nullable = false)
    private long version;

    /** Totales para las proyecciones de lectura, calculados por PostgreSQL en la consulta del expediente. */
    @org.hibernate.annotations.Formula("(select count(*) from reports r where r.incident_id = id)")
    private long reportCount;

    /** Número de reportes validados asociados actualmente. */
    @org.hibernate.annotations.Formula("(select count(*) from reports r where r.incident_id = id and r.status = 'VALIDATED')")
    private long validatedReportCount;

    /** Destino operativo de un expediente absorbido. */
    @ManyToOne(fetch = FetchType.LAZY)
    private Incident mergedInto;

    /**
     * Abre el expediente en la posición del alta.
     *
     * @param category clasificación sugerida
     * @param location ubicación operativa inmutable
     * @param now      instante de registro
     */
    public Incident(Category category, Location location, Instant now) {
        this.category = category;
        this.location = Objects.requireNonNull(location);
        this.status = IncidentStatus.PENDING;
        this.createdAt = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        this.updatedAt = createdAt;
    }

    /**
     * Actualiza la clasificación bajo el bloqueo del expediente.
     *
     * @param value categoría efectiva, o null al retirar la sugerencia
     * @param now   instante de la operación
     */
    public void classify(Category value, Instant now) {
        category = value;
        touch(now);
    }

    /**
     * Aplica la decisión de prioridad central o departamental en el expediente bloqueado.
     *
     * @param next nivel obligatorio distinto del vigente
     * @param now  instante de decisión
     * @throws ApiException estado no válido o mismo nivel (409)
     */
    public void prioritize(IncidentPriority next, Instant now) {
        Objects.requireNonNull(next);
        if ((status != IncidentStatus.PENDING && status != IncidentStatus.ASSIGNED_TO_DEPARTMENT) || priority == next) {
            throw new ApiException(HttpStatus.CONFLICT, "PRIORITY_CONFLICT", "No se puede aplicar esa prioridad.");
        }
        priority = next;
        touch(now);
    }

    /**
     * Actualiza la fecha sin retroceder respecto a la última modificación.
     *
     * @param now instante UTC de negocio
     */
    public void touch(Instant now) {
        updatedAt = BusinessTime.after(now, updatedAt);
    }

    /**
     * Registra el nuevo ámbito de gestión en el expediente bloqueado.
     *
     * @param destination unidad de destino
     * @param effective   categoría que queda en el expediente
     * @param at          instante de la decisión
     */
    public void refer(Department destination, Category effective, Instant at) {
        assignedDepartment = Objects.requireNonNull(destination);
        category = Objects.requireNonNull(effective);
        status = IncidentStatus.ASSIGNED_TO_DEPARTMENT;
        touch(at);
    }

    /**
     * Conserva la identidad del origen vacío y sus decisiones históricas.
     *
     * @param destination expediente que recibió su único reporte
     * @param at          instante de la reasociación
     */
    public void archiveInto(Incident destination, Instant at) {
        mergedInto = Objects.requireNonNull(destination);
        touch(at);
    }

}
