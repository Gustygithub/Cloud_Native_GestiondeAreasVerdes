package com.areasverdes.metricas.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declara los tópicos del contrato como beans NewTopic: el KafkaAdmin de Spring los crea al arrancar
 * si no existen (si ya existen con la misma cantidad de particiones, no hace nada). Todos los servicios
 * declaran la misma definición, así cualquiera puede levantar primero.
 * El factor de replicación y min.insync.replicas salen de app.kafka.topicos.* (3/2 en el clúster; 1/1 en tests).
 */
@Configuration
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class KafkaTopicosConfig {

    static final String SIETE_DIAS_MS = "604800000";
    static final String TREINTA_DIAS_MS = "2592000000";
    static final String CATORCE_DIAS_MS = "1209600000";

    private final MetricasKafkaProperties propiedades;

    public KafkaTopicosConfig(MetricasKafkaProperties propiedades) {
        this.propiedades = propiedades;
    }

    /** Eventos de reportes: 6 particiones (paralelismo de hasta 6 consumidores por grupo), retención 7 días. */
    @Bean
    public NewTopic topicoReportesEventos() {
        return base(KafkaTopicos.REPORTES_EVENTOS, KafkaTopicos.PARTICIONES_REPORTES)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                .config(TopicConfig.RETENTION_MS_CONFIG, SIETE_DIAS_MS)
                .build();
    }

    /** Eventos de mantenimientos: 3 particiones, retención 30 días (auditoría). */
    @Bean
    public NewTopic topicoMantenimientosEventos() {
        return base(KafkaTopicos.MANTENIMIENTOS_EVENTOS, KafkaTopicos.PARTICIONES_MANTENIMIENTOS)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                .config(TopicConfig.RETENTION_MS_CONFIG, TREINTA_DIAS_MS)
                .build();
    }

    /** Snapshots por área: compactado, Kafka conserva solo el último valor de cada key (areaVerdeId). */
    @Bean
    public NewTopic topicoMetricasArea() {
        return base(KafkaTopicos.METRICAS_AREA, KafkaTopicos.PARTICIONES_METRICAS)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT)
                .config(TopicConfig.MIN_CLEANABLE_DIRTY_RATIO_CONFIG, "0.1")
                .config(TopicConfig.SEGMENT_MS_CONFIG, "3600000")
                .config(TopicConfig.DELETE_RETENTION_MS_CONFIG, "86400000")
                .build();
    }

    /** DLT de reportes: mismas 6 particiones que el origen para que el recoverer conserve la partición. */
    @Bean
    public NewTopic topicoReportesEventosDlt() {
        return dlt(KafkaTopicos.REPORTES_EVENTOS_DLT, KafkaTopicos.PARTICIONES_REPORTES);
    }

    /** DLT de mantenimientos: mismas 3 particiones que el origen. */
    @Bean
    public NewTopic topicoMantenimientosEventosDlt() {
        return dlt(KafkaTopicos.MANTENIMIENTOS_EVENTOS_DLT, KafkaTopicos.PARTICIONES_MANTENIMIENTOS);
    }

    private NewTopic dlt(String nombre, int particiones) {
        return base(nombre, particiones)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                .config(TopicConfig.RETENTION_MS_CONFIG, CATORCE_DIAS_MS)
                .build();
    }

    private TopicBuilder base(String nombre, int particiones) {
        return TopicBuilder.name(nombre)
                .partitions(particiones)
                .replicas(propiedades.topicos().replicas())
                .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(propiedades.topicos().minIsr()));
    }
}
