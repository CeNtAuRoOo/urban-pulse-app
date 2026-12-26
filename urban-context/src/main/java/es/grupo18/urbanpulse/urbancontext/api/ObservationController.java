package es.grupo18.urbanpulse.urbancontext.api;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.service.ObservationFetchService;

/**
 * Endpoints REST de observaciones AEMET (DD-005 §7.2.1).
 *
 * Fetch on-demand:
 *   - con `featureId` → se consulta AEMET si la caché está caducada
 *   - sin `featureId` → solo se lee la BD (no se puede saber qué estación pedir)
 *
 * - GET /api/v1/urban-context/observations?featureId=..&from=..&to=..&page=0&size=20
 * - GET /api/v1/urban-context/observations/{id}
 * - GET /api/v1/urban-context/observations/latest?featureId=29067
 */
@RestController
@RequestMapping("/api/v1/urban-context")
public class ObservationController {

    private final ObservationFetchService observationFetchService;

    public ObservationController(ObservationFetchService observationFetchService) {
        this.observationFetchService = observationFetchService;
    }

    @GetMapping("/observations")
    public ResponseEntity<PageDTO<ObservationDTO>> listObservations(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String featureId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(
                observationFetchService.listObservations(featureId, from, to, page, size));
    }

    @GetMapping("/observations/{id}")
    public ResponseEntity<ObservationDTO> getObservationById(@PathVariable Integer id) {
        return ResponseEntity.ok(observationFetchService.getObservationById(id));
    }

    @GetMapping("/observations/latest")
    public ResponseEntity<ObservationDTO> getLatestObservation(@RequestParam String featureId) {
        return ResponseEntity.ok(observationFetchService.getLatest(featureId));
    }
}