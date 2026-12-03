package es.grupo18.urbanpulse.audit.security;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;
import es.grupo18.urbanpulse.audit.exception.ApiException;

/** REST síncrono sin caché ni redirects. El Bearer es opaco y solo viaja en Authorization. */
@Component
public class BackendIdentityClient {
    private final RestClient http;
    private final JsonMapper json = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build();

    public BackendIdentityClient(@Value("${audit.backend.base-url}") URI base,
            @Value("${audit.backend.service-key}") String serviceKey,
            @Value("${audit.backend.connect-timeout:2s}") Duration connect,
            @Value("${audit.backend.read-timeout:3s}") Duration read) {
        if (!("http".equals(base.getScheme()) || "https".equals(base.getScheme())) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !(base.getPath().isEmpty() || base.getPath().equals("/"))
                || serviceKey.length() < 32 || serviceKey.contains("\r") || serviceKey.contains("\n"))
            throw new IllegalArgumentException("Configuración de backend inválida.");
        for (Duration timeout : new Duration[]{connect, read})
            if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(30)) > 0)
                throw new IllegalArgumentException("Los timeouts deben estar entre 1 ms y 30 s.");
        var factory = new SimpleClientHttpRequestFactory() {
            @Override protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method); connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(connect); factory.setReadTimeout(read);
        http = RestClient.builder().baseUrl(base.toString()).requestFactory(factory)
            .defaultHeader("X-UrbanPulse-Service-Key", serviceKey).build();
    }

    public AuthorizedContext authorize(String token, UUID report) {
        String path = report == null ? "/internal/v1/audit-access/me"
            : "/internal/v1/audit-access/reports/" + report + "/history-context";
        try {
            return http.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON).exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    byte[] body = response.getBody().readNBytes(65537);
                    if (body.length > 65536) throw new BackendUnavailableException();
                    if (status == 401) throw new ApiException(401, "UNAUTHORIZED", "Autenticación no válida.");
                    if (status == 403) {
                        String code = json.readTree(body).path("code").asString();
                        if ("EMAIL_NOT_VERIFIED".equals(code) || "FORBIDDEN".equals(code))
                            throw new ApiException(403, code, "Permisos insuficientes.");
                        throw new BackendUnavailableException();
                    }
                    if (status == 404 && report != null && "REPORT_NOT_FOUND".equals(json.readTree(body).path("code").asString()))
                        throw ApiException.notFound();
                    if (status != 200 || response.getHeaders().getContentType() == null
                            || !MediaType.APPLICATION_JSON.isCompatibleWith(response.getHeaders().getContentType()))
                        throw new BackendUnavailableException();
                    var tree = json.readTree(body);
                    canonicalUuid(tree.path("userId").asString());
                    if (report != null) {
                        var history = tree.path("history");
                        canonicalUuid(history.path("reportId").asString());
                        canonicalUuid(history.path("incidentId").asString());
                        if (!history.path("visibleReporter").isMissingNode() && !history.path("visibleReporter").isNull())
                            canonicalUuid(history.path("visibleReporter").path("id").asString());
                    }
                    AuthorizedContext context = json.readValue(body, AuthorizedContext.class);
                    if (context == null) throw new BackendUnavailableException();
                    context.validate(report); return context;
                });
        } catch (ApiException ex) { throw ex; }
        catch (RuntimeException ex) { throw new BackendUnavailableException(); }
    }

    private void canonicalUuid(String raw) {
        if (raw == null || !UUID.fromString(raw).toString().equalsIgnoreCase(raw)) throw new BackendUnavailableException();
    }

    /** Sonda técnica, sin token de usuario ni consultas a rutas públicas. */
    public boolean available() {
        try { return Boolean.TRUE.equals(http.get().uri("/internal/v1/audit-access/health")
            .exchange((request, response) -> response.getStatusCode().value() == 204)); }
        catch (RuntimeException ex) { return false; }
    }
}
