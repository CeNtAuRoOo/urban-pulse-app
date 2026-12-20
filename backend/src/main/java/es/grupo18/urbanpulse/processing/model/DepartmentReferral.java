package es.grupo18.urbanpulse.processing.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.organization.model.Department;

/** Decisión departamental inmutable. Las relaciones conservan la identidad del catálogo. */
@Entity
@Table(name = "department_referrals")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DepartmentReferral {
    /** Identifica la decisión departamental aunque el expediente se transfiera de nuevo. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;
    /** Expediente al que pertenece el hecho de negocio. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Incident incident;
    /** Unidad anterior. Es null en la entrega inicial. */
    @ManyToOne(fetch = FetchType.LAZY)
    private Department fromDepartment;
    /** Unidad que recibe la responsabilidad. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Department toDepartment;
    /** Actor municipal que tomó la decisión. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "referred_by_user_id")
    private User referredBy;
    /** Clasificación que tenía el expediente al recibir el comando. */
    @ManyToOne(fetch = FetchType.LAZY)
    private Category previousCategory;
    /** Clasificación que queda vigente en la decisión. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Category category;
    /** Motivo interno normalizado. */
    @Column(nullable = false, length = 2000)
    private String reason;
    /** Instante UTC en que se decidió el cambio. */
    @Column(nullable = false)
    private Instant referredAt;

    /**
     * Captura el origen y la categoría anteriores antes de actualizar el expediente.
     *
     * @param incident  expediente bloqueado
     * @param target    departamento activo seleccionado
     * @param effective categoría efectiva de la decisión
     * @param actor     cuenta municipal que decide
     * @param reason    motivo normalizado
     * @param at        instante UTC de la decisión
     */
    public DepartmentReferral(Incident incident, Department target, Category effective, User actor, String reason,
            Instant at) {
        this.incident = incident;
        fromDepartment = incident.getAssignedDepartment();
        previousCategory = incident.getCategory();
        toDepartment = target;
        category = effective;
        referredBy = actor;
        this.reason = reason;
        referredAt = at;
    }
}
