package com.areasverdes.metricas.dto;

import java.time.Instant;

/**
 * Mensaje que terminó en un Dead Letter Topic, con la causa que dejó el DeadLetterPublishingRecoverer.
 * {@code grupoOriginal} es el consumer group que falló al procesarlo (header kafka_dlt-original-consumer-group):
 * varios grupos leen el mismo tópico (p. ej. metricas-tiempo-real y areas-reportes-sync), así que un mismo
 * mensaje inválido deja una entrada en el DLT por CADA grupo que lo rechazó.
 */
public record MensajeDlt(String topicoDlt, String topicoOriginal, Integer particionOriginal, Long offsetOriginal,
                         String grupoOriginal, String key, String excepcion, String causa, String valor, Instant recibidoEn) {
}
