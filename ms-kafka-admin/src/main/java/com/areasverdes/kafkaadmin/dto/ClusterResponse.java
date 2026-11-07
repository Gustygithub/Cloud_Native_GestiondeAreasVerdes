package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Estado del clúster: id, broker controlador y brokers activos. */
public record ClusterResponse(String clusterId, BrokerResponse controller, int cantidadBrokers, List<BrokerResponse> brokers) {
}
