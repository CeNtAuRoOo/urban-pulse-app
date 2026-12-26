package es.grupo18.urbanpulse.urbancontext.aemet;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import es.grupo18.urbanpulse.urbancontext.exception.ApiException;

/**
 * Cliente HTTP de AEMET OpenData (DD-005 RF-02 y §7.1).
 *
 * Flujo AEMET:
 *   1) GET /observacion/convencional/datos/estacion/{idema} con header `api_key`
 *      → devuelve un sobre con una URL de "datos".
 *   2) GET a esa URL → devuelve un JSON array de observaciones.
 *
 * Errores mapeados:
 *   - estado == 404 → ApiException(404) (estación inexistente)
 *   - estado == 401 → ApiException(502) (api_key inválida)
 *   - estado == 429 → ApiException(502) (rate limit; el fetch service hará fallback a caché)
 *   - otro != 200   → ApiException(502)
 *   - fallos de red → RuntimeException (el fetch service hará fallback a caché)
 */
@Component
public class AemetClient {

    private static final Logger log = LoggerFactory.getLogger(AemetClient.class);
    private static final ParameterizedTypeReference<List<AemetObservation>> LIST_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;
    private final AemetProperties props;

    public AemetClient(RestClient aemetRestClient, AemetProperties props) {
        this.restClient = aemetRestClient;
        this.props = props;
    }

    /**
     * Descarga las observaciones disponibles para una estación AEMET.
     * AEMET devuelve las últimas ~24 h del array de observaciones.
     */
    public List<AemetObservation> fetchStation(String idema) {
        if (!props.hasApiKey()) {
            throw new ApiException(500, "AEMET_API_KEY no configurada");
        }
        if (idema == null || idema.isBlank()) {
            throw new ApiException(400, "idema requerido");
        }

        AemetEnvelope envelope;
        try {
            envelope = restClient.get()
                    .uri("/observacion/convencional/datos/estacion/{idema}", idema)
                    .header("api_key", props.apiKey())
                    .retrieve()
                    .body(AemetEnvelope.class);
        } catch (Exception ex) {
            log.warn("Error consultando AEMET para {}: {}", idema, ex.getMessage());
            throw new RuntimeException("AEMET unreachable: " + ex.getMessage(), ex);
        }

        if (envelope == null) {
            throw new ApiException(502, "AEMET devolvió una respuesta vacía");
        }
        Integer estado = envelope.estado();
        if (estado == null) {
            throw new ApiException(502, "AEMET devolvió estado nulo");
        }
        if (estado == 404) {
            throw new ApiException(404, "Estación AEMET no encontrada: " + idema);
        }
        if (estado == 401) {
            throw new ApiException(502, "AEMET: api_key inválida o sin permisos");
        }
        if (estado == 429) {
            throw new ApiException(502, "AEMET: rate limit alcanzado");
        }
        if (estado != 200) {
            throw new ApiException(502,
                    "AEMET error " + estado + ": " + envelope.descripcion());
        }
        if (envelope.datos() == null || envelope.datos().isBlank()) {
            // 200 pero sin URL de datos: estación sin observaciones recientes.
            return List.of();
        }

        try {
            List<AemetObservation> data = restClient.get()
                    .uri(envelope.datos())
                    .retrieve()
                    .body(LIST_TYPE);
            return data == null ? List.of() : data;
        } catch (Exception ex) {
            log.warn("Error descargando datos AEMET para {}: {}", idema, ex.getMessage());
            throw new RuntimeException("AEMET data download failed: " + ex.getMessage(), ex);
        }
    }
}