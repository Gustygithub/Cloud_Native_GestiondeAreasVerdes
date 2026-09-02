package com.areasverdes.areas.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * RestClient hacia ms-reportes, con timeouts acotados. La resiliencia (retry/circuit
 * breaker) se aplica en {@code ReportesClient} con Resilience4j.
 */
@Configuration
public class RestClientConfig {

    @Value("${services.ms-reportes.base-url}")
    private String msReportesBaseUrl;

    @Bean
    public RestClient reportesRestClient() {
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.DEFAULTS
                .withConnectTimeout(Duration.ofSeconds(2))
                .withReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder()
                .baseUrl(msReportesBaseUrl)
                .requestFactory(ClientHttpRequestFactories.get(settings))
                .build();
    }
}
