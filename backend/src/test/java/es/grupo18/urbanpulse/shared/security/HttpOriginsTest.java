package es.grupo18.urbanpulse.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import tools.jackson.databind.json.JsonMapper;

class HttpOriginsTest {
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

    private ApplicationContextRunner context(String origins) throws java.io.IOException {
        var properties = PropertiesLoaderUtils.loadAllProperties("application.properties");
        properties.putAll(PropertiesLoaderUtils.loadAllProperties("application-test.properties"));
        properties.setProperty("security.jwt.allowed-origins", origins);
        return new ApplicationContextRunner().withUserConfiguration(SecurityConfig.class)
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withInitializer(c -> c.getEnvironment().getPropertySources()
                        .addFirst(new PropertiesPropertySource("isolated-auth", properties)));
    }
}
