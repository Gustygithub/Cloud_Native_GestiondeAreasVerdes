package com.areasverdes.reportes.config;

import com.areasverdes.reportes.mensajeria.DlqProperties;
import com.areasverdes.reportes.mensajeria.MensajeriaMonitorProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra los umbrales del monitor y la lista de DLQ (siempre, aunque la programación esté apagada). */
@Configuration
@EnableConfigurationProperties({MensajeriaMonitorProperties.class, DlqProperties.class})
public class MensajeriaPropertiesConfig {
}
