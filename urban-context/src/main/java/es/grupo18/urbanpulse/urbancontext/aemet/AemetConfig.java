package es.grupo18.urbanpulse.urbancontext.aemet;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configura el RestClient dedicado a AEMET. No reutiliza el RestClient.Builder
 * autoconfigurado para no acoplar timeouts a los del resto de la app.
 */
@Configuration
@EnableConfigurationProperties(AemetProperties.class)
public class AemetConfig {

    @Bean
    public RestClient aemetRestClient(AemetProperties props) {
        var factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = (int) props.httpTimeout().toMillis();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        return RestClient.builder()
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .build();
    }
}