package com.areasverdes.areas.messaging.kafka;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface KafkaOutboxEventoRepository extends JpaRepository<KafkaOutboxEvento, Long> {

    /** Pendientes en orden de creación (el relay respeta el orden por clave/área). */
    List<KafkaOutboxEvento> findTop200ByOrderByIdAsc();
}
