package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.*;

import es.grupo18.urbanpulse.audit.security.*;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

@ExtendWith(OutputCaptureExtension.class)
class BackendIdentityClientTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    HttpServer server;
    private final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    BackendIdentityClient client;
    volatile String body = "{}", contentType = "application/json";
    volatile int status = 200;
    final String valid = "{\"contractVersion\":1,\"userId\":\"019b0000-0000-7000-8000-000000000002\",\"auditRead\":true,\"securityRevision\":\"v1\",\"history\":null}";
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.getResponseHeaders().set("Location", "http://127.0.0.1:1/leak");
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
            }
        }); server.start();
        client = new BackendIdentityClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                BackendFixture.KEY, Duration.ofMillis(100), Duration.ofMillis(200), metrics);
    }
    @AfterEach void stop() { if (server != null) server.stop(0); executor.close(); }
    @Test void rejectsAmbiguousIncompleteUnexpectedOrOversizedResponses(CapturedOutput output) {
        for (String invalid : new String[]{"null", "[]", "{}", "not-json", valid + "{}", valid.replace("true", "\"true\""),
                valid.replace("\"contractVersion\":1", "\"contractVersion\":1,\"contractVersion\":1"),
                valid.replace("\"contractVersion\":1", "\"contractVersion\":2"), valid.replace("019b0000-0000-7000-8000-000000000002", "1-1-1-1-1"),
                valid.replace("\"history\":null", "\"extra\":true")}) {
            body = invalid; assertThatThrownBy(() -> client.authorize("opaque-secret-do-not-log", null)).isInstanceOf(BackendUnavailableException.class);
        }
        assertThat(output.getAll()).doesNotContain("opaque-secret-do-not-log", BackendFixture.KEY);
        assertThat(registry.get("urbanpulse.operation").tag("operation", "authorize_audit")
                .tag("outcome", "unavailable").timer().count()).isPositive();
    }
    @Test void refusesRedirectAndTechnicalDenialAndWrongContentType() {
        body = valid; status = 302;
        assertThatThrownBy(() -> client.authorize("opaque", null)).isInstanceOf(BackendUnavailableException.class);
        status = 403; body = "{\"code\":\"SERVICE_FORBIDDEN\"}";
        assertThatThrownBy(() -> client.authorize("opaque", null)).isInstanceOf(BackendUnavailableException.class);
        status = 200; body = valid; contentType = "text/html";
        assertThatThrownBy(() -> client.authorize("opaque", null)).isInstanceOf(BackendUnavailableException.class);
    }
    @Test void connectionFailureDoesNotReusePreviousDecision() {
        body = valid; assertThat(client.authorize("opaque", null).auditRead()).isTrue(); server.stop(0);
        assertThatThrownBy(() -> client.authorize("opaque", null)).isInstanceOf(BackendUnavailableException.class);
    }
    @Test void constructionDoesNotConnectAndRejectsInfiniteTimeouts() {
        var uri = URI.create("http://127.0.0.1:1");
        assertThatCode(() -> new BackendIdentityClient(uri, BackendFixture.KEY, Duration.ofMillis(100),
                Duration.ofMillis(100), metrics)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new BackendIdentityClient(uri, BackendFixture.KEY, Duration.ZERO,
                Duration.ofMillis(100), metrics)).isInstanceOf(IllegalArgumentException.class);
    }

    private final UUID report = UUID.fromString("019b0000-0000-7000-8000-000000000003");

    private String context(String names) {
        return valid.replace("\"history\":null", """
                "history":{"reportId":"%s","incidentId":"019b0000-0000-7000-8000-000000000004",
                "associatedAt":"2026-01-01T00:00:00Z","status":"VALIDATED","includeIncidentEvents":true,
                "identifyReporter":false,"visibleReporter":null,"reportVersion":1,"incidentVersion":2,
                "departmentNames":{%s}}
                """.formatted(report, names));
    }

    @Test
    void exactBytesRejectOnlyTheExcessEvenWithValidJson(CapturedOutput output) {
        String base = context("\"" + report + "\":\"Málaga 🚦 \\\"\"");
        for (int length : new int[] {65_536, 65_537, 1_572_863, 1_572_864, 1_572_865}) {
            body = base + " ".repeat(length - base.getBytes(StandardCharsets.UTF_8).length);
            assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSize(length);
            if (length <= 1_572_864) {
                assertThat(client.authorize("opaque", report).history().departmentNames())
                        .containsEntry(report, "Málaga 🚦 \"");
            } else {
                assertThatThrownBy(() -> client.authorize("opaque", report)).isInstanceOf(BackendUnavailableException.class);
                assertThat(output.getAll()).contains("CONTEXT_BYTE_LIMIT").doesNotContain("Málaga", BackendFixture.KEY);
            }
        }
    }

    @Test
    void acceptsOneThousandFullLabelsButRejectsAliasesDuplicatesInvalidTextAndExtraDestinations() {
        var entries = new java.util.ArrayList<String>();
        for (int i = 0; i < 1_000; i++) {
            entries.add("\"" + new UUID(0, i) + "\":\"" + "🚦".repeat(120) + "\"");
        }
        body = context(String.join(",", entries));
        assertThat(client.authorize("opaque", report).history().departmentNames()).hasSize(1_000);
        String entry = "\"" + report + "\":\"Destino\"";
        for (String invalid : List.of(String.join(",", entries) + "," + entry, entry + "," + entry,
                entry + "," + entry.toUpperCase(java.util.Locale.ROOT), "\"1-1-1-1-1\":\"Texto\"",
                "\"" + report + "\":123", entry.replace("Destino", "\\uD800a"), entry.replace("Destino", "🚦".repeat(121)))) {
            body = context(invalid);
            assertThatThrownBy(() -> client.authorize("opaque", report)).isInstanceOf(BackendUnavailableException.class);
        }
    }
}
