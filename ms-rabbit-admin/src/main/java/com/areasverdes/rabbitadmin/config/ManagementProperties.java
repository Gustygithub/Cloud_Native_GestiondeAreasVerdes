package com.areasverdes.rabbitadmin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** HTTP API de gestión de RabbitMQ ({@code rabbitmq.management.*} en application.yml). */
@ConfigurationProperties(prefix = "rabbitmq.management")
public record ManagementProperties(
        String url,
        String user,
        String password,
        @DefaultValue("/") String vhost,
        @DefaultValue("5000") int timeoutMs) {
}
