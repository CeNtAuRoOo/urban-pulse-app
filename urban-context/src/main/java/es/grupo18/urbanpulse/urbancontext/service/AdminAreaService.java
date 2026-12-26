package es.grupo18.urbanpulse.urbancontext.service;

import java.util.List;
import java.util.Optional;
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

/**
 * Servicio para barrios, distritos y lookup de área administrativa
 * (DD-005 §7.2.1 y §7.3).
 *
 * Los barrios y distritos se almacenan como features con `type`
 * "barrio" / "distrito" (valor configurable por si la ingesta usa
 * otras etiquetas).
 */
@Service
@Transactional(readOnly = true)
public class AdminAreaService {

    /** Tipo usado en `contexto_urbano.type` para barrios. */
    public static final String NEIGHBORHOOD_TYPE = "barrio";
    /** Tipo usado en `contexto_urbano.type` para distritos. */
    public static final String DISTRICT_TYPE = "distrito";

    private final FeatureRepository featureRepository;
    private final FeatureService featureService;

    public AdminAreaService(FeatureRepository featureRepository,
                            FeatureService featureService) {
        this.featureRepository = featureRepository;
        this.featureService = featureService;
    }

    public PageDTO<FeatureDTO> listNeighborhoods(Integer page, int size) {
        return listByType(NEIGHBORHOOD_TYPE, page, size);
    }

    public PageDTO<FeatureDTO> listDistricts(Integer page, int size) {
        return listByType(DISTRICT_TYPE, page, size);
    }

    private PageDTO<FeatureDTO> listByType(String type, Integer page, int size) {
        if (page == null || page < 0 || size <= 0) {
            throw new ApiException(400, "Página y tamaño inválidos");
        }
        Pageable pageable = PageRequest.of(page, size);
        Page<Feature> result = featureRepository.findByType(type, pageable);
        List<FeatureDTO> dtos = result.getContent().stream()
                .map(featureService::toDTO)
                .collect(Collectors.toList());
        return new PageDTO<>(dtos, result.getTotalElements(), result.getSize(), result.getNumber());
    }

    /**
     * Busca el área administrativa que contiene el punto. Si `targetType`
     * es null, busca barrio o distrito (el orden lo decide la BD).
     */
    public Optional<FeatureDTO> lookupArea(double lat, double lon, String targetType) {
        List<Feature> areas = featureRepository.findContaining(lat, lon, targetType);
        return areas.stream().findFirst().map(featureService::toDTO);
    }
}