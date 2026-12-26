package es.grupo18.urbanpulse.urbancontext.aemet;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración de la integración con AEMET (DD-005 §7.1, §7.3).
 *
 * Valores por defecto:
 *   aemet.base-url=https://opendata.aemet.es/opendata/api
 *   aemet.api-key=<obligatorio, vía AEMET_API_KEY>
 *   aemet.cache-ttl=PT30M
 *   aemet.http-timeout=PT10S
 */
@ConfigurationProperties(prefix = "aemet")
public record AemetProperties(
        String baseUrl,
        String apiKey,
        Duration cacheTtl,
        Duration httpTimeout) {

    public AemetProperties {
        if (baseUrl == null || baseUrl.isEmpty()) {
            baseUrl = "https://opendata.aemet.es/opendata/api";
        }
        if (cacheTtl == null || cacheTtl.isZero() || cacheTtl.isNegative()) {
            cacheTtl = Duration.ofMinutes(30);
        }
        if (httpTimeout == null || httpTimeout.isZero() || httpTimeout.isNegative()) {
            httpTimeout = Duration.ofSeconds(10);
        }
    }

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}