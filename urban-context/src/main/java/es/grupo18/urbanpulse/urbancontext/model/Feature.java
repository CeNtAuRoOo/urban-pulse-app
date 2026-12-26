package es.grupo18.urbanpulse.urbancontext.model;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.hibernate.annotations.Formula;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entidad Feature — refleja la tabla `urban_context.contexto_urbano`.
 *
 * El schema se anota explícitamente en @Table para no depender de
 * `hibernate.default_schema`. Coherente con DD-005 §7.3.
 */
@Entity
@Table(name = "contexto_urbano", schema = "urban_context")
public class Feature {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "feature_id", nullable = false, unique = true)
    private String featureId;

    @Column(name = "source_table", nullable = false, length = 255)
    private String sourceTable;

    @Column(nullable = false)
    private String name;

    private String type;
    private String category;
    private String description;
    private String address;
    private String phone;
    private String email;
    private String url;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> attributes = new HashMap<>();

    @Column(name = "validation_status", length = 32)
    private String validationStatus;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Formula("ST_Y(ST_Transform(geom, 4326))")
    private Double lat;

    @Formula("ST_X(ST_Transform(geom, 4326))")
    private Double lon;

    protected Feature() {}

    public Feature(String featureId, String sourceTable, String name, String category) {
        this.featureId = featureId;
        this.sourceTable = sourceTable;
        this.name = name;
        this.category = category;
        this.updatedAt = Instant.now();
    }

    public Integer getId() { return id; }
    public String getFeatureId() { return featureId; }
    public String getSourceTable() { return sourceTable; }
    public String getName() { return name; }
    public String getType() { return type; }
    public String getCategory() { return category; }
    public String getDescription() { return description; }
    public String getAddress() { return address; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getUrl() { return url; }
    public Map<String, Object> getAttributes() { return attributes; }
    public String getValidationStatus() { return validationStatus; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Double getLat() { return lat; }
    public Double getLon() { return lon; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Feature)) return false;
        Feature that = (Feature) o;
        return Objects.equals(featureId, that.featureId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(featureId);
    }
}