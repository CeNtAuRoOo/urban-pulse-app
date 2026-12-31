package es.grupo18.urbanpulse.attachment.service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import es.grupo18.urbanpulse.shared.observability.OperationMetrics;
import es.grupo18.urbanpulse.shared.storage.StorageProperties;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/**
 * SDK síncrono real y un servidor de bucle local. Los plazos breves solo rigen
 * en esta prueba.
 */
class ObjectStorageServiceTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger progress = new AtomicInteger();
    private HttpServer server;
    private S3Client s3;
    private ObjectStorageService storage;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(workers);
        server.createContext("/", this::reply);
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        s3 = S3Client.builder().endpointOverride(uri).region(Region.EU_CENTRAL_1).forcePathStyle(true)
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMillis(1400))
                        .apiCallAttemptTimeout(Duration.ofMillis(850)))
                .build();
        storage = new ObjectStorageService(metrics, s3, new StorageProperties(uri, "eu-central-1", "fixture"));
        assertThat(storage.download("warmup")).containsExactly(1);
        assertThat(registry.get("urbanpulse.operation").tag("operation", "storage_download")
                .tag("outcome", "success").timer().count()).isOne();
    }

    private void reply(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestURI().getPath().substring("/fixture/".length());
        active.incrementAndGet();
        try (exchange) {
            switch (key) {
                case "maximum", "excess" -> {
                    byte[] data = new byte[ImageSanitizer.MAX_BYTES + (key.equals("excess") ? 1 : 0)];
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write(data);
                }
                case "truncated" -> {
                    exchange.sendResponseHeaders(200, 3);
                    exchange.getResponseBody().write(1);
                }
                case "slow", "pause", "headers" -> {
                    if (key.equals("headers"))
                        TimeUnit.MILLISECONDS.sleep(2600);
                    exchange.sendResponseHeaders(200, 0);
                    var stream = exchange.getResponseBody();
                    for (int i = 0; i < 24; i++) {
                        stream.write(new byte[4096]);
                        stream.flush();
                        progress.incrementAndGet();
                        if (key.equals("pause") && i == 0)
                            TimeUnit.MILLISECONDS.sleep(2600);
                        else if (key.equals("slow"))
                            TimeUnit.MILLISECONDS.sleep(100);
                    }
                }
                default -> {
                    exchange.sendResponseHeaders(200, 1);
                    exchange.getResponseBody().write(1);
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            active.decrementAndGet();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "headers", "pause", "slow" })
    void budgetIncludesTheEntireTransfer(String key) {
        long start = System.nanoTime();
        Throwable failure = catchThrowable(() -> storage.download(key));
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        System.out.printf("S3 local %s elapsed=%d ms progress=%d outcome=%s%n", key, elapsed, progress.get(),
                failure == null ? "complete" : failure.getClass().getSimpleName());
        assertThat(failure).isInstanceOf(SdkException.class).hasStackTraceContaining("Timeout");
        if (!key.equals("headers"))
            assertThat(progress.get()).isPositive();
        assertThat(elapsed).isLessThan(2300);
        assertThat(storage.download("next")).containsExactly(1);
        await().atMost(Duration.ofSeconds(4)).until(() -> active.get() == 0);
        assertThat(progress.get()).isLessThan(24);
    }

    @Test
    void enforcesBytesAndRejectsTruncation() {
        assertThat(storage.download("maximum")).hasSize(ImageSanitizer.MAX_BYTES);
        assertThatThrownBy(() -> storage.download("excess")).hasStackTraceContaining("Object exceeds allowed size");
        assertThatThrownBy(() -> storage.download("truncated")).isInstanceOf(RuntimeException.class);
        assertThat(registry.get("urbanpulse.operation").tag("operation", "storage_download")
                .tag("outcome", "failure").timer().count()).isEqualTo(2);
        assertThat(storage.download("next")).containsExactly(1);
    }

    @AfterEach
    void close() {
        if (s3 != null)
            s3.close();
        server.stop(0);
        workers.shutdownNow();
        workers.close();
    }
}
