package com.areasverdes.rabbitadmin.config;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Infraestructura de RabbitMQ del administrador: el {@link RabbitAdmin} (canal AMQP, que Boot
 * arma desde {@code spring.rabbitmq.*}) y el cliente de la HTTP API de gestión (basic auth).
 */
@Configuration
@EnableConfigurationProperties({ManagementProperties.class, RabbitAdminProperties.class})
public class RabbitAdminConfig {

    /** AmqpAdmin con el que RabbitAdminService declara y elimina colas, exchanges y bindings. */
    @Bean
    public RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        RabbitAdmin admin = new RabbitAdmin(connectionFactory);
        // No declara nada al arrancar (este servicio no define topología propia) y, si una
        // declaración falla en el broker, la excepción llega al servicio que la traduce a HTTP.
        admin.setAutoStartup(false);
        admin.setIgnoreDeclarationExceptions(false);
        return admin;
    }

    @Bean
    public RestClient managementRestClient(ManagementProperties props) {
        Duration timeout = Duration.ofMillis(props.timeoutMs());
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);

        return RestClient.builder()
                .baseUrl(props.url())
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> {
                    headers.setBasicAuth(props.user(), props.password());
                    headers.set(HttpHeaders.ACCEPT, "application/json");
                })
                .build();
    }
}
