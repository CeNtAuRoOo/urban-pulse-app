package es.grupo18.urbanpulse.urbancontext.aemet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Sobre que devuelve AEMET en la primera llamada:
 *
 *   { "descripcion": "Éxito", "estado": 200,
 *     "datos": "https://opendata.aemet.es/opendata/sh/...",
 *     "metadatos": "https://opendata.aemet.es/opendata/sh/..." }
 *
 * `estado` != 200 indica error (401 auth, 404 estación inexistente, 429 rate limit).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AemetEnvelope(
        String descripcion,
        Integer estado,
        String datos,
        String metadatos) {
}