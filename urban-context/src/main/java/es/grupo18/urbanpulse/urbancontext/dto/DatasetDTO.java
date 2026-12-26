package es.grupo18.urbanpulse.urbancontext.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;

public class DatasetDTO {

    @JsonProperty("id")
    private Integer id;

    @JsonProperty("datasetId")
    private String datasetId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("description")
    private String description;

    @JsonProperty("sourceType")
    private String sourceType;

    @JsonProperty("dataType")
    private String dataType;

    @JsonProperty("isActive")
    private Boolean isActive;

    @JsonProperty("version")
    private String version;

    @JsonProperty("dataValidityStart")
    private Instant dataValidityStart;

    @JsonProperty("dataValidityEnd")
    private Instant dataValidityEnd;

    public DatasetDTO() {}

    public DatasetDTO(Integer id, String datasetId, String name, String description,
                      String sourceType, String dataType, Boolean isActive, String version,
                      Instant dataValidityStart, Instant dataValidityEnd) {
        this.id = id;
        this.datasetId = datasetId;
        this.name = name;
        this.description = description;
        this.sourceType = sourceType;
        this.dataType = dataType;
        this.isActive = isActive;
        this.version = version;
        this.dataValidityStart = dataValidityStart;
        this.dataValidityEnd = dataValidityEnd;
    }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getDatasetId() { return datasetId; }
    public void setDatasetId(String datasetId) { this.datasetId = datasetId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getDataType() { return dataType; }
    public void setDataType(String dataType) { this.dataType = dataType; }
    public Boolean getIsActive() { return isActive; }
    public void setIsActive(Boolean isActive) { this.isActive = isActive; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public Instant getDataValidityStart() { return dataValidityStart; }
    public void setDataValidityStart(Instant dataValidityStart) { this.dataValidityStart = dataValidityStart; }
    public Instant getDataValidityEnd() { return dataValidityEnd; }
    public void setDataValidityEnd(Instant dataValidityEnd) { this.dataValidityEnd = dataValidityEnd; }
}