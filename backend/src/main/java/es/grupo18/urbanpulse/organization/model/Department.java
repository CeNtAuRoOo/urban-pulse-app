package es.grupo18.urbanpulse.organization.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

import es.grupo18.urbanpulse.shared.time.BusinessTime;

/**
 * Unidad municipal compartida por administración, invitaciones y pertenencias históricas.
 */
@Entity
@Table(name = "departments")
public class Department {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 20)
    private String code;

    @Column(length = 500)
    private String description;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Constructor reservado a JPA.
     */
    protected Department() {
    }

    /**
     * Crea la unidad con el mismo instante inicial de alta y actualización.
     *
     * @param fields campos normalizados cuya unicidad se ha comprobado
     * @param active estado inicial
     * @param now    hora de negocio del alta
     */
    public Department(CatalogFields fields, boolean active, Instant now) {
        this.name = fields.name();
        this.code = fields.code();
        this.description = fields.description();
        this.active = active;
        this.createdAt = BusinessTime.after(now);
        this.updatedAt = createdAt;
    }

    /**
     * Aplica el estado completo bajo bloqueo, sin alterar la fecha de un parche equivalente.
     *
     * @param fields   valores finales, incluidos los que se conservan
     * @param enabled  actividad final compatible con el trabajo abierto
     * @param observed lectura del reloj de negocio
     * @return true si corresponde registrar un cambio
     */
    public boolean update(CatalogFields fields, boolean enabled, Instant observed) {
        if (name.equals(fields.name()) && code.equals(fields.code())
                && Objects.equals(description, fields.description()) && active == enabled) {
            return false;
        }
        name = fields.name();
        code = fields.code();
        description = fields.description();
        active = enabled;
        updatedAt = BusinessTime.after(observed, updatedAt, createdAt);
        return true;
    }

    /** {@return identidad de la unidad municipal} */
    public UUID getId() {
        return id;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return nombre normalizado, único por índice SQL
     */
    public String getName() {
        return name;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return código normalizado, único por índice SQL
     */
    public String getCode() {
        return code;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return descripción opcional; cadena vacía cuando PATCH borra contenido
     */
    public String getDescription() {
        return description;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return true si admite nuevas invitaciones y canjes
     */
    public boolean isActive() {
        return active;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return instante UTC de inserción JPA, inmutable después del alta
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Expone el estado persistente compartido por los casos de uso.
     *
     * @return instante del último cambio persistido por JPA
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
