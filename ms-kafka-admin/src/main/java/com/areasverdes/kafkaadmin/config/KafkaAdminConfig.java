package com.areasverdes.kafkaadmin.config;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Infraestructura de Kafka del administrador: un {@link AdminClient} armado desde
 * {@code spring.kafka.bootstrap-servers} con timeouts acotados. Crear el cliente no abre
 * conexiones: si el clúster está caído el servicio arranca igual y cada llamada responde 503.
 */
@Configuration
@EnableConfigurationProperties(KafkaAdminProperties.class)
public class KafkaAdminConfig {

    @Bean(destroyMethod = "close")
    public AdminClient kafkaAdminClient(KafkaProperties kafkaProperties, KafkaAdminProperties props) {
        return AdminClient.create(propiedadesAdminClient(kafkaProperties.getBootstrapServers(),
                kafkaProperties.getClientId(), props));
    }

    /** Propiedades del AdminClient; público para que los tests armen clientes con los mismos tiempos. */
    public static Map<String, Object> propiedadesAdminClient(List<String> bootstrapServers, String clientId,
                                                             KafkaAdminProperties props) {
        Map<String, Object> config = new HashMap<>();
        config.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, String.join(",", bootstrapServers));
        if (clientId != null && !clientId.isBlank()) {
            config.put(AdminClientConfig.CLIENT_ID_CONFIG, clientId);
        }
        config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, props.requestTimeoutMs());
        config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, props.apiTimeoutMs());
        // Sin esperas largas entre reconexiones a un broker caído.
        config.put(AdminClientConfig.RECONNECT_BACKOFF_MAX_MS_CONFIG, 1000);
        return config;
    }
}
