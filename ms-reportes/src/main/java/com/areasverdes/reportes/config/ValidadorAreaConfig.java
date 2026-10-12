package com.areasverdes.reportes.config;

import com.areasverdes.reportes.client.AreasClient;
import com.areasverdes.reportes.client.AreasRpcClient;
import com.areasverdes.reportes.client.ValidadorArea;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Elige cómo ReporteService valida el área al crear un reporte (para comparar en la demo):
 *
 *   app.areas.consulta-modo: rabbit   → AreasRpcClient (Request/Reply sobre RabbitMQ, por defecto)
 *   app.areas.consulta-modo: http     → AreasClient (REST + Resilience4j + JWT)
 *
 * Los dos clientes existen siempre como beans; este @Primary decide cuál se inyecta.
 */
@Configuration
public class ValidadorAreaConfig {

    private static final Logger log = LoggerFactory.getLogger(ValidadorAreaConfig.class);

    public static final String MODO_RABBIT = "rabbit";
    public static final String MODO_HTTP = "http";

    @Bean
    @Primary
    public ValidadorArea validadorArea(@Value("${app.areas.consulta-modo:rabbit}") String modo,
                                       AreasRpcClient rpc, AreasClient http) {
        ValidadorArea elegido = switch (modo.trim().toLowerCase()) {
            case MODO_RABBIT -> rpc;
            case MODO_HTTP -> http;
            default -> throw new IllegalArgumentException(
                    "app.areas.consulta-modo inválido: '" + modo + "' (valores: rabbit, http)");
        };
        log.info("[RPC] Validación de áreas al crear reportes: modo '{}' ({})", modo.trim().toLowerCase(),
                elegido == rpc ? "Request/Reply sobre RabbitMQ" : "HTTP a ms-areas");
        return elegido;
    }
}
