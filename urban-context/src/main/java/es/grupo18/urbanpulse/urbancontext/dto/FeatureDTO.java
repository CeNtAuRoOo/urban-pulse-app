package es.grupo18.urbanpulse.urbancontext.dto;

import java.util.List;
import java.util.Map;

public class FeatureDTO {

    private Integer id;
    private String featureId;
    private String sourceTable;
    private String name;
    private String type;
    private String category;
    private String description;
    private String address;
    private String phone;
    private String email;
    private String url;
    private List<Double> latitude;
    private List<Double> longitude;
    private String validationStatus;
    private Map<String, String> attributes;

    public FeatureDTO() {}

    public FeatureDTO(Integer id, String featureId, String sourceTable, String name,
                      String type, String category, String description, String address,
                      String phone, String email, String url,
                      List<Double> latitude, List<Double> longitude,
                      String validationStatus, Map<String, String> attributes) {
        this.id = id;
        this.featureId = featureId;
        this.sourceTable = sourceTable;
        this.name = name;
        this.type = type;
        this.category = category;
        this.description = description;
        this.address = address;
        this.phone = phone;
        this.email = email;
        this.url = url;
        this.latitude = latitude;
        this.longitude = longitude;
        this.validationStatus = validationStatus;
        this.attributes = attributes;
    }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getFeatureId() { return featureId; }
    public void setFeatureId(String featureId) { this.featureId = featureId; }
    public String getSourceTable() { return sourceTable; }
    public void setSourceTable(String sourceTable) { this.sourceTable = sourceTable; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public List<Double> getLatitude() { return latitude; }
    public void setLatitude(List<Double> latitude) { this.latitude = latitude; }
    public List<Double> getLongitude() { return longitude; }
    public void setLongitude(List<Double> longitude) { this.longitude = longitude; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public Map<String, String> getAttributes() { return attributes; }
    public void setAttributes(Map<String, String> attributes) { this.attributes = attributes; }
}