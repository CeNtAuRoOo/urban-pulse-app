package es.grupo18.urbanpulse.urbancontext.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.urbancontext.dto.FeatureDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.service.FeatureService;

/**
 * Endpoints REST de features (DD-005 §7.2.1).
 *
 * - GET /api/v1/urban-context/features            (filtros: type, source, lat/lon/radius)
 * - GET /api/v1/urban-context/features/{featureId}
 * - GET /api/v1/urban-context/features/by-source  (compatibilidad)
 * - GET /api/v1/urban-context/features/nearest    (compatibilidad)
 */
@RestController
@RequestMapping("/api/v1/urban-context")
public class FeatureController {

    private final FeatureService featureService;

    public FeatureController(FeatureService featureService) {
        this.featureService = featureService;
    }

    /**
     * Búsqueda de features con filtros combinables:
     * - si llegan `lat`, `lon`, `radiusMeters`: búsqueda por proximidad.
     * - si llega `source`: filtro por `source_table`.
     * - si llega `type`: filtro por tipo.
     * - en otro caso: listado paginado de todos.
     */
    @GetMapping("/features")
    public ResponseEntity<PageDTO<FeatureDTO>> listFeatures(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) Integer radiusMeters) {

        if (lat != null && lon != null && radiusMeters != null) {
            return ResponseEntity.ok(
                    featureService.searchNearby(lat, lon, radiusMeters, type, page, size));
        }
        if (source != null && !source.isEmpty()) {
            return ResponseEntity.ok(
                    featureService.getFeaturesBySourceTable(source, page, size));
        }
        return ResponseEntity.ok(featureService.getFeaturesByType(type, page, size));
    }

    @GetMapping("/features/{featureId}")
    public ResponseEntity<FeatureDTO> getFeatureById(@PathVariable String featureId) {
        return ResponseEntity.ok(featureService.getFeatureByFeatureId(featureId));
    }

    /**
     * Compatibilidad con el contrato anterior basado en `?source=`.
     * Equivale a `GET /features?source=...`.
     */
    @GetMapping("/features/by-source")
    public ResponseEntity<PageDTO<FeatureDTO>> findBySource(
            @RequestParam String source,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(featureService.getFeaturesBySourceTable(source, page, size));
    }

    /**
     * Compatibilidad con el endpoint anterior `/features/nearest`.
     * Equivale a `GET /features?lat=..&lon=..&radiusMeters=..`.
     */
    @GetMapping("/features/nearest")
    public ResponseEntity<PageDTO<FeatureDTO>> findNearestFeatures(
            @RequestParam Double lat,
            @RequestParam Double lon,
            @RequestParam(defaultValue = "5") Integer radiusKm,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") int size) {
        int radiusMeters = radiusKm * 1000;
        return ResponseEntity.ok(
                featureService.searchNearby(lat, lon, radiusMeters, null, page, size));
    }
}