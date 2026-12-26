package es.grupo18.urbanpulse.urbancontext.aemet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * DTO para una observación de AEMET tal como llega en el JSON del endpoint
 * `/observacion/convencional/datos/estacion/{idema}`.
 *
 * Campos relevantes según la documentación de AEMET OpenData:
 *   - idema: identificador de estación (p. ej. "29067" Málaga)
 *   - fint:  fecha/hora de la observación (ISO-8601 con sufijo "UTC")
 *   - ta:    temperatura (°C)
 *   - hr:    humedad relativa (%)
 *   - vv:    velocidad del viento (m/s)
 *   - dv:    dirección del viento (grados)
 *   - prec:  precipitación (mm)
 *   - pres:  presión (hPa)
 *
 * `ignoreUnknown` porque AEMET devuelve ~40 campos y solo usamos unos pocos.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AemetObservation(
        String idema,
        String fint,
        Double ta,
        Double hr,
        Double vv,
        Double dv,
        Double prec,
        Double pres) {
}