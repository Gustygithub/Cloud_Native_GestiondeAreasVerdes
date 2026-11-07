package com.areasverdes.kafkaadmin.dto;

/**
 * Tópico en un listado. {@code interno}: tópico propio de Kafka (__consumer_offsets...).
 * {@code protegido}: no se puede eliminar por la API (interno o parte de la plataforma).
 */
public record TopicResumenResponse(String nombre, int particiones, int factorReplicacion, boolean interno, boolean protegido) {
}
