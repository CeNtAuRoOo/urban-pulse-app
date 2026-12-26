package es.grupo18.urbanpulse.urbancontext.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.urbancontext.dto.FeatureDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Feature;
import es.grupo18.urbanpulse.urbancontext.repository.FeatureRepository;

@Service
@Transactional(readOnly = true)
public class FeatureService {

    /** Límite superior de tamaño de página (DD-005 §7.2.1: límites documentados). */
    public static final int MAX_PAGE_SIZE = 500;

    private final FeatureRepository featureRepository;

    public FeatureService(FeatureRepository featureRepository) {
        this.featureRepository = featureRepository;
    }

    public Feature getFeatureById(Integer id) {
        return featureRepository.findById(id)
                .orElseThrow(() -> new ApiException(404, "Feature no encontrada: " + id));
    }

    public FeatureDTO getFeatureByFeatureId(String featureId) {
        Feature f = featureRepository.findByFeatureId(featureId)
                .orElseThrow(() -> new ApiException(404, "Feature no encontrada: " + featureId));
        return toDTO(f);
    }

    public PageDTO<FeatureDTO> getFeaturesByType(String type, Integer page, int size) {
        validatePagination(page, size);
        Pageable pageable = PageRequest.of(page, size);
        Page<Feature> result = (type == null || type.isEmpty())
                ? featureRepository.findAll(pageable)
                : featureRepository.findByType(type, pageable);
        return toPageDTO(result);
    }

    public PageDTO<FeatureDTO> getFeaturesBySourceTable(String sourceTable, Integer page, int size) {
        validatePagination(page, size);
        Pageable pageable = PageRequest.of(page, size);
        Page<Feature> result = featureRepository.findBySourceTable(sourceTable, pageable);
        return toPageDTO(result);
    }

    public PageDTO<FeatureDTO> searchNearby(double lat, double lon, int radiusMeters,
                                            String type, Integer page, int size) {
        validatePagination(page, size);
        if (radiusMeters <= 0) {
            throw new ApiException(400, "radiusMeters debe ser > 0");
        }
        Pageable pageable = PageRequest.of(page, size);
        Page<Feature> result = featureRepository.searchNearby(lat, lon, radiusMeters, type, pageable);
        return toPageDTO(result);
    }

    private void validatePagination(Integer page, int size) {
        if (page == null || page < 0) {
            throw new ApiException(400, "page debe ser >= 0");
        }
        if (size <= 0 || size > MAX_PAGE_SIZE) {
            throw new ApiException(400, "size debe estar entre 1 y " + MAX_PAGE_SIZE);
        }
    }

    private PageDTO<FeatureDTO> toPageDTO(Page<Feature> page) {
        List<FeatureDTO> dtos = page.getContent().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
        return new PageDTO<>(dtos, page.getTotalElements(), page.getSize(), page.getNumber());
    }

    public FeatureDTO toDTO(Feature f) {
        List<Double> lat = f.getLat() == null ? null : List.of(f.getLat());
        List<Double> lon = f.getLon() == null ? null : List.of(f.getLon());
        return new FeatureDTO(
                f.getId(),
                f.getFeatureId(),
                f.getSourceTable(),
                f.getName(),
                f.getType(),
                f.getCategory(),
                f.getDescription(),
                f.getAddress(),
                f.getPhone(),
                f.getEmail(),
                f.getUrl(),
                lat,
                lon,
                f.getValidationStatus(),
                stringifyAttributes(f.getAttributes())
        );
    }

    private Map<String, String> stringifyAttributes(Map<String, Object> raw) {
        if (raw == null) return null;
        Map<String, String> result = new HashMap<>(raw.size());
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            result.put(e.getKey(), e.getValue() == null ? null : e.getValue().toString());
        }
        return result;
    }
}