package com.areasverdes.areas.messaging.kafka;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Evento Kafka pendiente de publicar (outbox PROPIO del stream de auditoría, independiente del
 * outbox de RabbitMQ). Se guarda en la MISMA transacción que el mantenimiento: si hay rollback
 * desaparece con ella; si confirma, KafkaOutboxRelay lo publica y borra la fila solo cuando el
 * broker confirma la escritura (acks=all). Así un clúster Kafka caído o un proceso que muere entre
 * el commit y el envío no pierde el evento: se reintenta con backoff hasta que se publique.
 */
@Entity
@Table(name = "kafka_outbox_evento", indexes = @Index(name = "ix_kafka_outbox_clave", columnList = "clave"))
public class KafkaOutboxEvento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String topico;

    /** key del registro Kafka (areaVerdeId): define la partición y el orden por área. */
    @Column(nullable = false)
    private String clave;

    /** eventId del evento: es estable entre reintentos, los consumidores deduplican por él. */
    @Column(name = "event_id", nullable = false, unique = true)
    private String eventId;

    @Column(nullable = false)
    private String tipo;

    /** Evento serializado como JSON. */
    @Column(nullable = false, length = 10000)
    private String payload;

    @Column(nullable = false)
    private int intentos = 0;

    @Column(name = "ultimo_error", length = 1000)
    private String ultimoError;

    @Column(name = "creado_en", nullable = false)
    private Instant creadoEn = Instant.now();

    /** Backoff: antes de este instante el relay no lo reintenta. null = cuanto antes. */
    @Column(name = "proximo_intento_en")
    private Instant proximoIntentoEn;

    protected KafkaOutboxEvento() {
    }

    public KafkaOutboxEvento(String topico, String clave, String eventId, String tipo, String payload) {
        this.topico = topico;
        this.clave = clave;
        this.eventId = eventId;
        this.tipo = tipo;
        this.payload = payload;
    }

    public void registrarFallo(String error, Instant proximoIntento) {
        this.intentos++;
        this.ultimoError = error == null ? null : (error.length() > 1000 ? error.substring(0, 1000) : error);
        this.proximoIntentoEn = proximoIntento;
    }

    public Long getId() { return id; }
    public String getTopico() { return topico; }
    public String getClave() { return clave; }
    public String getEventId() { return eventId; }
    public String getTipo() { return tipo; }
    public String getPayload() { return payload; }
    public int getIntentos() { return intentos; }
    public String getUltimoError() { return ultimoError; }
    public Instant getCreadoEn() { return creadoEn; }
    public Instant getProximoIntentoEn() { return proximoIntentoEn; }
}
