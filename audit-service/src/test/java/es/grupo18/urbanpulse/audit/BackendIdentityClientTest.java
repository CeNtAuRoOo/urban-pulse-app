package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.*;
import es.grupo18.urbanpulse.audit.security.*;

@ExtendWith(OutputCaptureExtension.class)
class BackendIdentityClientTest {
    HttpServer server;
    BackendIdentityClient client;
    volatile String body = "{}", contentType = "application/json";
    volatile int status = 200;
    final String valid = "{\"contractVersion\":1,\"userId\":\"019b0000-0000-7000-8000-000000000002\",\"auditRead\":true,\"securityRevision\":\"v1\",\"history\":null}";
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.getResponseHeaders().set("Location", "http://127.0.0.1:1/leak");
            byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        }); server.start();
        client = new BackendIdentityClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), BackendFixture.KEY, Duration.ofMillis(100), Duration.ofMillis(200));
    }
    @AfterEach void stop() { server.stop(0); }
    @Test void rejectsAmbiguousIncompleteUnexpectedOrOversizedResponses(CapturedOutput output) {
        for (String invalid : new String[]{"null", "[]", "{}", "not-json", valid + "{}", valid.replace("true", "\"true\""),
                valid.replace("\"contractVersion\":1", "\"contractVersion\":1,\"contractVersion\":1"),
                valid.replace("\"contractVersion\":1", "\"contractVersion\":2"), valid.replace("019b0000-0000-7000-8000-000000000002", "1-1-1-1-1"),
                valid.replace("\"history\":null", "\"extra\":true"), "x".repeat(65537)}) {
            body = invalid; assertThatThrownBy(() -> client.authorize("opaque-secret-do-not-log", null)).isInstanceOf(BackendUnavailableException.class);
        }
        assertThat(output.getAll()).doesNotContain("opaque-secret-do-not-log", BackendFixture.KEY);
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
        assertThatCode(() -> new BackendIdentityClient(uri, BackendFixture.KEY, Duration.ofMillis(100), Duration.ofMillis(100))).doesNotThrowAnyException();
        assertThatThrownBy(() -> new BackendIdentityClient(uri, BackendFixture.KEY, Duration.ZERO, Duration.ofMillis(100))).isInstanceOf(IllegalArgumentException.class);
    }
}
