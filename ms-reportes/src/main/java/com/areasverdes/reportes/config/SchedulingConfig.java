package com.areasverdes.reportes.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Habilita las tareas programadas (MensajeriaMonitor). Se puede apagar con
 * {@code mensajeria.monitor.habilitado=false} (los tests lo hacen: no hay broker).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "mensajeria.monitor", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
