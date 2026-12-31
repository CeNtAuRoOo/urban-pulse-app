package es.grupo18.urbanpulse.audit.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.audit.config.SecurityConfig;
import es.grupo18.urbanpulse.audit.exception.ProblemHandler;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;
import es.grupo18.urbanpulse.shared.security.HttpOrigins;

class HttpOriginsTest {
    private static final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private static final OperationMetrics metrics = new OperationMetrics(registry);
    @Test
    void acceptsOnlyExplicitHttpOriginsAtConfigurationTime() {
        var allowed = List.of("http://localhost:8888", "https://example.org", "http://[::1]:8080/");
        assertThat(HttpOrigins.checked(allowed)).isEqualTo(allowed);
        assertThatThrownBy(() -> HttpOrigins.checked(List.of())).isInstanceOf(IllegalArgumentException.class);
        for (String invalid : List.of("", "*", "https://*.example.org", "https://host/path", "//host",
                "https://name@host", "http://host:0", "http://host:65536", "http://host:", "file:///tmp",
                "http://", "http://host?key=value", "http://host#fragment", "http://host,https://other")) {
            assertThatThrownBy(() -> HttpOrigins.checked(List.of("https://example.org", invalid)))
                    .as(invalid).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsMisconfiguredOriginsDuringStartup() throws Exception {
        context("http://localhost:8888,https://example.org,http://[::1]:8080/").run(c -> assertThat(c).hasNotFailed());
        for (String invalid : List.of("", "*", "https://*.example.org", "https://host/path", "//host",
                "https://name@host", "http://host:0", "http://host:65536", "http://host:", "file:///tmp",
                "http://", "http://host?key=value", "http://host#fragment")) {
            context(invalid.isEmpty() ? invalid : "https://example.org," + invalid)
                    .run(c -> assertThat(c).as(invalid).hasFailed());
        }
    }

    @EnableWebSecurity
    static class TestWeb { }

    private WebApplicationContextRunner context(String origins) {
        return new WebApplicationContextRunner().withUserConfiguration(TestWeb.class, SecurityConfig.class,
                ProblemHandler.class)
                .withInitializer(c -> c.getBeanFactory().setConversionService(
                        new ApplicationConversionService()))
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withBean(BackendIdentityClient.class, () -> new BackendIdentityClient(URI.create("http://127.0.0.1:9"),
                        "k".repeat(32), Duration.ofSeconds(1), Duration.ofSeconds(1), metrics))
                .withPropertyValues("audit.cursor-secret=BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
                        "audit.allowed-origins=" + origins);
    }
}
