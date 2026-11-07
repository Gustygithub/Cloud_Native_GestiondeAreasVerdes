package com.areasverdes.kafkaadmin.dto;

/** Un broker del clúster. {@code rack} es null si el broker no lo declara (broker.rack). */
public record BrokerResponse(int id, String host, int port, String rack) {
}
