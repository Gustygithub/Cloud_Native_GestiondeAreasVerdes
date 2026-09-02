package com.areasverdes.reportes.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * RestClient hacia ms-areas, con timeouts de conexión y lectura acotados para que una
 * demora del otro servicio no bloquee este. La resiliencia (retry/circuit breaker) se
 * aplica en {@code AreasClient} con Resilience4j.
 */
@Configuration
public class RestClientConfig {

    @Value("${services.ms-areas.base-url}")
    private String msAreasBaseUrl;

    @Bean
    public RestClient areasRestClient() {
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.DEFAULTS
                .withConnectTimeout(Duration.ofSeconds(2))
                .withReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder()
                .baseUrl(msAreasBaseUrl)
                .requestFactory(ClientHttpRequestFactories.get(settings))
                .build();
    }
}
