package es.grupo18.urbanpulse.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.shared.pagination.CursorCodec;

class SecurityConfigTest {
    @Test
    void nonWebContextsKeepCryptoWithoutRequiringHttpSecurityOrExternalServices() throws Exception {
        var properties = PropertiesLoaderUtils.loadAllProperties("application.properties");
        properties.putAll(PropertiesLoaderUtils.loadAllProperties("application-test.properties"));
        new ApplicationContextRunner().withUserConfiguration(SecurityConfig.class)
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addFirst(new PropertiesPropertySource("isolated-auth", properties)))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(JwtEncoder.class)
                        .hasSingleBean(CursorCodec.class).doesNotHaveBean(SecurityFilterChain.class));
    }
}
