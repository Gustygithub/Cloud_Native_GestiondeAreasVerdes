package com.areasverdes.kafkaadmin.dto;

/** Una configuración del tópico; {@code origen} es el ConfigSource de Kafka (DYNAMIC_TOPIC_CONFIG, DEFAULT_CONFIG...). */
public record ConfigResponse(String nombre, String valor, String origen, boolean porDefecto, boolean sensible) {
}
