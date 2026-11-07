package com.areasverdes.areas.entity;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Registro de idempotencia del consumidor Kafka: un eventId ya procesado no se vuelve a aplicar.
 * Kafka entrega at-least-once (reintentos, rebalanceos, reinicios antes del commit del offset), así
 * que el mismo evento puede llegar más de una vez. eventId es la PK → única por definición.
 */
@Entity
@Table(name = "evento_procesado")
public class EventoProcesado {

    @Id
    @Column(name = "event_id", length = 64)
    private String eventId;

    @Column(name = "consumidor", nullable = false, length = 64)
    private String consumidor;

    @Column(name = "procesado_en", nullable = false)
    private Instant procesadoEn;

    protected EventoProcesado() {
    }

    public EventoProcesado(String eventId, String consumidor, Instant procesadoEn) {
        this.eventId = eventId;
        this.consumidor = consumidor;
        this.procesadoEn = procesadoEn;
    }

    public String getEventId() {
        return eventId;
    }

    public String getConsumidor() {
        return consumidor;
    }

    public Instant getProcesadoEn() {
        return procesadoEn;
    }
}
