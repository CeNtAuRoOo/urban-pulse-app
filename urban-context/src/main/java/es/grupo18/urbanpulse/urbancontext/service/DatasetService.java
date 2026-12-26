package es.grupo18.urbanpulse.urbancontext.service;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.urbancontext.dto.DatasetDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Dataset;
import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;

@Service
@Transactional(readOnly = true)
public class DatasetService {

    private final DatasetRepository datasetRepository;

    public DatasetService(DatasetRepository datasetRepository) {
        this.datasetRepository = datasetRepository;
    }

    public Dataset getDatasetById(String datasetId) {
        return datasetRepository.findByDatasetId(datasetId)
                .orElseThrow(() -> new ApiException(404, "Dataset no encontrado: " + datasetId));
    }

    public PageDTO<DatasetDTO> listDatasets(Integer page, int size) {
        if (page == null || page < 0 || size <= 0) {
            throw new ApiException(400, "Página y tamaño inválidos");
        }
        Pageable pageable = PageRequest.of(page, size);
        Page<Dataset> result = datasetRepository.findAllByIsActiveTrue(pageable);
        List<DatasetDTO> dtos = result.getContent().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
        return new PageDTO<>(dtos, result.getTotalElements(), result.getSize(), result.getNumber());
    }

    public DatasetDTO toDTO(Dataset d) {
        return new DatasetDTO(
                d.getId(),
                d.getDatasetId(),
                d.getName(),
                d.getDescription(),
                d.getSourceType(),
                d.getDataType(),
                d.getIsActive(),
                d.getVersion(),
                d.getDataValidityStart(),
                d.getDataValidityEnd());
    }
}