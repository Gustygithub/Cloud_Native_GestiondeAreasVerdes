package com.areasverdes.rabbitadmin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Orígenes que pueden llamar a la API desde un navegador ({@code security.cors.allowed-origins}
 * en application.yml; en el entorno, {@code CORS_ALLOWED_ORIGINS} separado por comas).
 */
@ConfigurationProperties(prefix = "security.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
