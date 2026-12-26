package es.grupo18.urbanpulse.urbancontext.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.urbancontext.dto.FeatureDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.service.AdminAreaService;

/**
 * Endpoints REST de áreas administrativas (DD-005 §7.2.1).
 *
 * - GET /api/v1/urban-context/neighborhoods
 * - GET /api/v1/urban-context/districts
 * - GET /api/v1/urban-context/areas/lookup?lat=..&lon=..[&type=..]
 */
@RestController
@RequestMapping("/api/v1/urban-context")
public class AdminAreaController {

    private final AdminAreaService adminAreaService;

    public AdminAreaController(AdminAreaService adminAreaService) {
        this.adminAreaService = adminAreaService;
    }

    @GetMapping("/neighborhoods")
    public ResponseEntity<PageDTO<FeatureDTO>> listNeighborhoods(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminAreaService.listNeighborhoods(page, size));
    }

    @GetMapping("/districts")
    public ResponseEntity<PageDTO<FeatureDTO>> listDistricts(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminAreaService.listDistricts(page, size));
    }

    @GetMapping("/areas/lookup")
    public ResponseEntity<FeatureDTO> lookupArea(
            @RequestParam Double lat,
            @RequestParam Double lon,
            @RequestParam(required = false) String type) {
        return adminAreaService.lookupArea(lat, lon, type)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.noContent().build());
    }
}