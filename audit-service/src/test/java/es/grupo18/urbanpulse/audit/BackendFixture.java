package es.grupo18.urbanpulse.audit;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;
import es.grupo18.urbanpulse.audit.dto.HistoryEventDTO;
import es.grupo18.urbanpulse.audit.security.AuthorizedContext;

/** Doble HTTP explícito: decisiones predefinidas, sin SQL ni verificación/emisión JWT. */
final class BackendFixture implements AutoCloseable {
    static final String KEY = "integration-technical-key-at-least-32-characters";
    final HttpServer server;
    private final JsonMapper json = JsonMapper.builder().build();
    private final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    final AtomicInteger calls = new AtomicInteger();
    volatile CountDownLatch holdResponse;
    volatile String lastAuthorization, lastKey, lastPath, mode = "normal", status = "VALIDATED";
    volatile UUID incident = id(20);
    volatile long version;
    volatile boolean admin = true, auditor = true, coordinator = true, identifyReporter = true;
    BackendFixture() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
                    lastKey = exchange.getRequestHeaders().getFirst("X-UrbanPulse-Service-Key");
                    lastPath = exchange.getRequestURI().getPath();
                    String path = lastPath, bearer = lastAuthorization;
                    int code = 200; String body;
                    if (!KEY.equals(lastKey)) { code = 403; body = "{\"code\":\"SERVICE_FORBIDDEN\"}"; }
                    else if (mode.equals("unavailable")) { code = 503; body = "{}"; }
                    else if (path.endsWith("/health")) { exchange.sendResponseHeaders(204, -1); return; }
                    else if (mode.equals("unauthorized") || bearer == null || !bearer.matches("Bearer fixture-[1-7]")) {
                        code = 401; body = "{}";
                    } else if (mode.equals("unverified")) { code = 403; body = "{\"code\":\"EMAIL_NOT_VERIFIED\"}"; }
                    else if (mode.equals("malformed")) { body = "{\"contractVersion\":1}"; }
                    else {
                        int user = Integer.parseInt(bearer.substring(bearer.length() - 1));
                        boolean history = path.contains("/reports/");
                        boolean allowed = user == 1 || user == 2 || user == 4 || (user == 5 && coordinator && status.equals("VALIDATED"));
                        if (history && (!path.contains(id(30).toString()) || !allowed)) {
                            code = 404; body = "{\"code\":\"REPORT_NOT_FOUND\"}";
                        } else {
                            boolean identify = user != 5 && identifyReporter;
                            var h = history ? new AuthorizedContext.History(id(30), incident, Instant.parse("2026-11-30T10:00:00Z"), status,
                                status.equals("VALIDATED"), identify, identify ? new HistoryEventDTO.Actor(id(1), "Titular") : null,
                                version, 0L, Map.of(id(10), "Vías públicas")) : null;
                            body = json.writeValueAsString(new AuthorizedContext(1, id(user),
                                (user == 2 && admin) || (user == 3 && auditor), "revision-" + admin + auditor, h));
                        }
                    }
                    var gate = holdResponse;
                    if (gate != null) {
                        try {
                            // El cliente debe agotar su plazo. Si no lo hace, la respuesta válida hace fallar el ensayo.
                            if (gate.await(10, TimeUnit.SECONDS)) return;
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(code, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            server.start();
        } catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
    String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    void reset() { mode = "normal"; status = "VALIDATED"; incident = id(20); version = 0; admin = auditor = coordinator = identifyReporter = true; calls.set(0); }
    @Override public void close() { server.stop(0); executor.close(); }
    private static UUID id(int value) { return UUID.fromString("019b0000-0000-7000-8000-" + String.format("%012d", value)); }
}
