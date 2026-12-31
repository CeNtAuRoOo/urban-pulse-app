package es.grupo18.urbanpulse.audit.security;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

/**
 * REST síncrono sin caché ni redirects. El Bearer es opaco y solo viaja en
 * Authorization.
 */
@Component
public class BackendIdentityClient {
    /**
     * Límite del contrato interno, incluidos escapes, envoltura y 1.000 destinos
     * completos.
     */
    public static final int MAX_BYTES = 1_536 * 1_024;
    private static final Logger log = LoggerFactory.getLogger(BackendIdentityClient.class);
    private final RestClient http;
    private final OperationMetrics metrics;
    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .build();

    /**
     * Fija un único origen de confianza y deshabilita las redirecciones para
     * proteger las credenciales.
     *
     * @param base       origen HTTP o HTTPS del dominio
     * @param serviceKey secreto técnico de entre 32 y 1024 caracteres ASCII
     *                   visibles
     * @param connect    plazo de conexión entre 1 ms y 30 s
     * @param read       plazo de lectura entre 1 ms y 30 s
     * @param metrics    tiempo de la decisión completa, incluida la validación del
     *                   contenido
     * @throws IllegalArgumentException si la configuración es inválida
     */
    public BackendIdentityClient(@Value("${audit.backend.base-url}") URI base,
            @Value("${audit.backend.service-key}") String serviceKey,
            @Value("${audit.backend.connect-timeout:2s}") Duration connect,
            @Value("${audit.backend.read-timeout:3s}") Duration read, OperationMetrics metrics) {
        this.metrics = metrics;
        if (!("http".equals(base.getScheme()) || "https".equals(base.getScheme())) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !(base.getPath().isEmpty() || base.getPath().equals("/"))
                || !serviceKey.matches("[!-~]{32,1024}"))
            throw new IllegalArgumentException("Configuración de backend inválida.");
        for (Duration timeout : new Duration[] { connect, read })
            if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(30)) > 0)
                throw new IllegalArgumentException("Los timeouts deben estar entre 1 ms y 30 s.");
        var factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(read);
        http = RestClient.builder().baseUrl(base.toString()).requestFactory(factory)
                .defaultHeader("X-UrbanPulse-Service-Key", serviceKey).build();
    }

    /**
     * Resuelve identidad y permiso sin almacenar el resultado. Rechaza antes de
     * proyectar los cuerpos
     * que excedan 1.572.864 bytes o mil destinos distintos.
     *
     * @param token  credencial Bearer del usuario sin el prefijo
     * @param report reporte del historial o null para consultar el permiso general
     * @return decisión validada para esa misma petición
     * @throws ApiException si el dominio deniega acceso o no puede garantizarse el
     *                      contexto
     */
    public AuthorizedContext authorize(String token, UUID report) {
        long start = System.nanoTime();
        String outcome = "unavailable";
        try {
            AuthorizedContext context = decision(token, report);
            outcome = "success";
            return context;
        } catch (ApiException ex) {
            if (ex.status() < 500)
                outcome = "denied";
            throw ex;
        } finally {
            String operation = report == null ? "authorize_audit" : "authorize_history";
            metrics.duration(operation, outcome, start);
            log.atDebug().addKeyValue("event", "DELEGATED_ACCESS")
                    .addKeyValue("operation", operation).addKeyValue("outcome", outcome)
                    .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000.0)
                    .log("Consulta de autorización municipal");
        }
    }

    private AuthorizedContext decision(String token, UUID report) {
        String path = report == null ? "/internal/v1/audit-access/me"
                : "/internal/v1/audit-access/reports/" + report + "/history-context";
        try {
            return http.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header(RequestCorrelation.HEADER, RequestCorrelation.id())
                    .accept(MediaType.APPLICATION_JSON).exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        byte[] body = response.getBody().readNBytes(MAX_BYTES + 1);
                        if (body.length > MAX_BYTES) {
                            log.atWarn().addKeyValue("event", "CONTEXT_BYTE_LIMIT")
                                    .log("El contexto supera el límite de bytes");
                            throw new BackendUnavailableException();
                        }
                        if (status == 401)
                            throw new ApiException(401, "UNAUTHORIZED", "Autenticación no válida.");
                        if (status == 403) {
                            String code = json.readTree(body).path("code").asString();
                            if ("EMAIL_NOT_VERIFIED".equals(code) || "FORBIDDEN".equals(code))
                                throw new ApiException(403, code, "Permisos insuficientes.");
                            throw new BackendUnavailableException();
                        }
                        if (status == 404 && report != null
                                && "REPORT_NOT_FOUND".equals(json.readTree(body).path("code").asString()))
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
                            var names = history.path("departmentNames");
                            if (!names.isObject() || names.size() > 1_000)
                                throw new BackendUnavailableException();
                            var ids = new HashSet<UUID>();
                            for (String key : names.propertyNames()) {
                                if (!ids.add(canonicalUuid(key)) || !names.get(key).isString())
                                    throw new BackendUnavailableException();
                            }
                            if (!history.path("visibleReporter").isMissingNode()
                                    && !history.path("visibleReporter").isNull())
                                canonicalUuid(history.path("visibleReporter").path("id").asString());
                        }
                        AuthorizedContext context = json.treeToValue(tree, AuthorizedContext.class);
                        if (context == null)
                            throw new BackendUnavailableException();
                        context.validate(report);
                        return context;
                    });
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BackendUnavailableException();
        }
    }

    private UUID canonicalUuid(String raw) {
        if (raw == null || !UUID.fromString(raw).toString().equalsIgnoreCase(raw))
            throw new BackendUnavailableException();
        return UUID.fromString(raw);
    }

    /**
     * Consulta la sonda técnica sin una credencial de usuario.
     *
     * @return true únicamente si el dominio confirma disponibilidad con 204
     */
    public boolean available() {
        try {
            return Boolean.TRUE.equals(http.get().uri("/internal/v1/audit-access/health")
                    .header(RequestCorrelation.HEADER, RequestCorrelation.id())
                    .exchange((request, response) -> response.getStatusCode().value() == 204));
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
