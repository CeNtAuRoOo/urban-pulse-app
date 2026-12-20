package es.grupo18.urbanpulse.urban_context.api;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;
import es.grupo18.urbanpulse.urban_context.service.UrbanAssetService;

/**
 * Consulta de activos urbanos para cuentas activas con correo verificado y JWT vigente. La cadena compartida revalida
 * identidad y revocación en cada petición; no hay autorización por propietario ni operaciones de escritura.
 */
@RestController
@RequestMapping("/api/v1/urban-assets")
public class UrbanAssetController {

    private final UrbanAssetService service;

    /**
     * Vincula la ruta de lectura con el servicio del catálogo.
     *
     * @param service servicio de consulta espacial
     */
    public UrbanAssetController(UrbanAssetService service) {
        this.service = service;
    }

    /**
     * Selecciona el catálogo navegable o la consulta acotada por distancia según los parámetros.
     *
     * @param jwt credencial del titular del cursor
     * @param type origen opcional
     * @param latitude latitud para la selección espacial
     * @param longitude longitud para la selección espacial
     * @param radiusMeters radio inclusivo de 1 a 5.000 metros
     * @param cursor continuación exclusiva del catálogo
     * @param pageSize tamaño de catálogo, 20 si se omite
     * @return página de catálogo o selección de proximidad
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> search(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String type,
            @RequestParam(required = false) Double latitude, @RequestParam(required = false) Double longitude,
            @RequestParam(required = false) Double radiusMeters, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer pageSize) {
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (latitude != null || longitude != null || radiusMeters != null) {
            if (cursor != null || pageSize != null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                        "La búsqueda de proximidad no admite cursor ni pageSize.");
            }
            return response.body(service.nearby(type, latitude, longitude, radiusMeters));
        }
        return response.body(service.catalog(DatabaseJwtAuthenticationConverter.subject(jwt), type, cursor,
                pageSize == null ? 20 : pageSize));
    }
}
