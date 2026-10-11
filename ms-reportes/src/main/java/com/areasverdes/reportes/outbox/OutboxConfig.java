package com.areasverdes.reportes.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Registra OutboxProperties. */
@Configuration
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfig {

    /** Ciclo del relay, limpieza y monitor del outbox. Se apaga con outbox.programado-habilitado=false. */
    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(prefix = "outbox", name = "programado-habilitado", havingValue = "true", matchIfMissing = true)
    static class Programacion {
    }
}
