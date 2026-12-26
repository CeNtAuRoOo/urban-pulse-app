package es.grupo18.urbanpulse.urbancontext.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * DTO de observación AEMET. Todos los campos de medida son nullable porque
 * AEMET puede omitir algunos (p. ej. estación sin sensor de presión).
 */
public class ObservationDTO {

    @JsonProperty("id") private Integer id;
    @JsonProperty("featureId") private String featureId;
    @JsonProperty("datasetId") private Integer datasetId;
    @JsonProperty("timestamp") private Instant timestamp;
    @JsonProperty("temperatureCelsius") private Double temperatureCelsius;
    @JsonProperty("humidityPercent") private Double humidityPercent;
    @JsonProperty("windSpeedKmh") private Double windSpeedKmh;
    @JsonProperty("windDirectionDegrees") private Double windDirectionDegrees;
    @JsonProperty("precipitationMm") private Double precipitationMm;
    @JsonProperty("pressureHpa") private Double pressureHpa;
    @JsonProperty("createdAt") private Instant createdAt;

    public ObservationDTO() {}

    public ObservationDTO(Integer id, String featureId, Integer datasetId, Instant timestamp,
                          Double temperatureCelsius, Double humidityPercent, Double windSpeedKmh,
                          Double windDirectionDegrees, Double precipitationMm, Double pressureHpa,
                          Instant createdAt) {
        this.id = id;
        this.featureId = featureId;
        this.datasetId = datasetId;
        this.timestamp = timestamp;
        this.temperatureCelsius = temperatureCelsius;
        this.humidityPercent = humidityPercent;
        this.windSpeedKmh = windSpeedKmh;
        this.windDirectionDegrees = windDirectionDegrees;
        this.precipitationMm = precipitationMm;
        this.pressureHpa = pressureHpa;
        this.createdAt = createdAt;
    }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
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
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}