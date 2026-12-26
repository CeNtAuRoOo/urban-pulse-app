package es.grupo18.urbanpulse.urbancontext.model;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entidad Observation — refleja `urban_context.observations` (AEMET).
 *
 * Columnas según V1__create_tables.sql + V2__observations_extended.sql.
 * `feature_id` aquí es el identificador de la estación/observación AEMET
 * (p. ej. "29067" para Málaga), NO necesariamente una fila de `contexto_urbano`.
 *
 * `timestamp` es palabra reservada en PostgreSQL; la columna se crea entrecomillada
 * en la migración (`"timestamp"`). Hibernate la referencia sin comillas y PostgreSQL
 * la resuelve correctamente (lowercase). No es necesario quoting en la entidad.
 */
@Entity
@Table(name = "observations", schema = "urban_context")
public class Observation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "feature_id", nullable = false, length = 255)
    private String featureId;

    @Column(name = "dataset_id")
    private Integer datasetId;

    @Column(name = "timestamp", nullable = false)
    private Instant timestamp;

    @Column(name = "temperature_celsius")
    private Double temperatureCelsius;

    @Column(name = "humidity_percent")
    private Double humidityPercent;

    @Column(name = "wind_speed_kmh")
    private Double windSpeedKmh;

    @Column(name = "wind_direction_degrees")
    private Double windDirectionDegrees;

    @Column(name = "precipitation_mm")
    private Double precipitationMm;

    @Column(name = "pressure_hpa")
    private Double pressureHpa;

    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    protected Observation() {}

    public Observation(String featureId, Instant timestamp) {
        this.featureId = featureId;
        this.timestamp = timestamp;
        this.createdAt = Instant.now();
    }

    public Integer getId() { return id; }
    public String getFeatureId() { return featureId; }
    public void setFeatureId(String featureId) { this.featureId = featureId; }
    public Integer getDatasetId() { return datasetId; }
    public void setDatasetId(Integer datasetId) { this.datasetId = datasetId; }
    public Instant getTimestamp() { return timestamp; }
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }
    public Double getTemperatureCelsius() { return temperatureCelsius; }
    public void setTemperatureCelsius(Double v) { this.temperatureCelsius = v; }
    public Double getHumidityPercent() { return humidityPercent; }
    public void setHumidityPercent(Double v) { this.humidityPercent = v; }
    public Double getWindSpeedKmh() { return windSpeedKmh; }
    public void setWindSpeedKmh(Double v) { this.windSpeedKmh = v; }
    public Double getWindDirectionDegrees() { return windDirectionDegrees; }
    public void setWindDirectionDegrees(Double v) { this.windDirectionDegrees = v; }
    public Double getPrecipitationMm() { return precipitationMm; }
    public void setPrecipitationMm(Double v) { this.precipitationMm = v; }
    public Double getPressureHpa() { return pressureHpa; }
    public void setPressureHpa(Double v) { this.pressureHpa = v; }
    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Observation)) return false;
        Observation that = (Observation) o;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}