package es.grupo18.urbanpulse.urbancontext.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.urbancontext.dto.DatasetDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.model.Dataset;
import es.grupo18.urbanpulse.urbancontext.service.DatasetService;

/**
 * Endpoints REST de datasets (DD-005 §7.2.1).
 *
 * - GET /api/v1/urban-context/datasets
 * - GET /api/v1/urban-context/datasets/{datasetId}
 */
@RestController
@RequestMapping("/api/v1/urban-context")
public class DatasetController {

    private final DatasetService datasetService;

    public DatasetController(DatasetService datasetService) {
        this.datasetService = datasetService;
    }

    @GetMapping("/datasets")
    public ResponseEntity<PageDTO<DatasetDTO>> listDatasets(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(datasetService.listDatasets(page, size));
    }

    @GetMapping("/datasets/{datasetId}")
    public ResponseEntity<DatasetDTO> getDatasetById(@PathVariable String datasetId) {
        Dataset d = datasetService.getDatasetById(datasetId);
        return ResponseEntity.ok(datasetService.toDTO(d));
    }
}