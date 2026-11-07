package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.dto.ClusterResponse;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Estado del clúster Kafka (id, controller y brokers). Solo Admin. */
@RestController
@RequestMapping("/api/kafka/cluster")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class ClusterController {

    private final KafkaAdminService servicio;

    public ClusterController(KafkaAdminService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public ClusterResponse describir() {
        return servicio.describirCluster();
    }
}
