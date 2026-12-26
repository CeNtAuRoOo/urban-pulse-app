package es.grupo18.urbanpulse.urbancontext.model;

import java.time.Instant;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entidad Dataset — refleja la tabla `urban_context.datasets` escrita por
 * `ingesta_urban_context.py`.
 *
 * El schema se anota explícitamente en @Table para no depender de
 * `hibernate.default_schema` (que puede no aplicarse si hay perfiles o
 * configuraciones que lo pisan). Coherente con DD-005 §7.3.
 */
@Entity
@Table(name = "datasets", schema = "urban_context")
public class Dataset {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "dataset_id", nullable = false, unique = true)
    private String datasetId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "source_type", nullable = false, length = 100)
    private String sourceType;

    @Column(name = "data_type", nullable = false, length = 50)
    private String dataType;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @Column(length = 16)
    private String version;

    @Column(name = "data_validity_start")
    private Instant dataValidityStart;

    @Column(name = "data_validity_end")
    private Instant dataValidityEnd;

    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected Dataset() {}

    public Dataset(String datasetId, String name, String sourceType,
                   String dataType, Boolean isActive) {
        this.datasetId = datasetId;
        this.name = name;
        this.sourceType = sourceType;
        this.dataType = dataType;
        this.isActive = Objects.requireNonNull(isActive, "isActive");
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public Integer getId() { return id; }
    public String getDatasetId() { return datasetId; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getSourceType() { return sourceType; }
    public String getDataType() { return dataType; }
    public Boolean getIsActive() { return isActive; }
    public String getVersion() { return version; }
    public Instant getDataValidityStart() { return dataValidityStart; }
    public Instant getDataValidityEnd() { return dataValidityEnd; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    @JsonIgnore
    public boolean isActive() {
        return Boolean.TRUE.equals(isActive);
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Dataset)) return false;
        Dataset dataset = (Dataset) o;
        return Objects.equals(datasetId, dataset.datasetId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(datasetId);
    }
}