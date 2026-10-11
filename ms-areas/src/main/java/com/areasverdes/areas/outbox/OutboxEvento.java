package com.areasverdes.areas.outbox;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Evento de dominio guardado en la MISMA transacción que el cambio de datos (Transactional Outbox).
 * El OutboxRelay lo publica después y lo marca ENVIADO solo cuando el broker lo confirma.
 */
@Entity
@Table(name = "outbox_evento", indexes = {
        @Index(name = "ix_outbox_estado", columnList = "estado"),
        @Index(name = "ix_outbox_agregado", columnList = "agregado")})
public class OutboxEvento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String exchange;

    @Column(name = "routing_key", nullable = false)
    private String routingKey;

    /** Evento serializado como JSON. */
    @Column(nullable = false, length = 10000)
    private String payload;

    /** Clase del evento, para el header __TypeId__ (los consumidores igual usan TypePrecedence.INFERRED). */
    @Column(nullable = false)
    private String tipo;

    /**
     * Clave del agregado (p. ej. "mantenimiento:5"). Los eventos de un mismo agregado se publican en
     * orden: uno no sale mientras haya uno anterior del mismo agregado sin enviar.
     */
    @Column(nullable = false)
    private String agregado;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EstadoOutbox estado = EstadoOutbox.PENDIENTE;

    @Column(nullable = false)
    private int intentos = 0;

    @Column(name = "ultimo_error", length = 1000)
    private String ultimoError;

    @Column(name = "creado_en", nullable = false)
    private Instant creadoEn = Instant.now();

    @Column(name = "enviado_en")
    private Instant enviadoEn;

    /** Backoff: antes de este instante el relay no lo reintenta. null = cuanto antes. */
    @Column(name = "proximo_intento_en")
    private Instant proximoIntentoEn;

    protected OutboxEvento() {
    }

    public OutboxEvento(String exchange, String routingKey, String payload, String tipo, String agregado) {
        this.exchange = exchange;
        this.routingKey = routingKey;
        this.payload = payload;
        this.tipo = tipo;
        this.agregado = agregado;
    }

    public void marcarEnviado() {
        this.estado = EstadoOutbox.ENVIADO;
        this.enviadoEn = Instant.now();
        this.ultimoError = null;
        this.proximoIntentoEn = null;
    }

    /** Registra un intento fallido; devuelve true si con este llegó al máximo y pasó a FALLIDO. */
    public boolean registrarFallo(String error, int maxIntentos, Instant proximoIntento) {
        this.intentos++;
        this.ultimoError = error == null ? null : (error.length() > 1000 ? error.substring(0, 1000) : error);
        if (this.intentos >= maxIntentos) {
            this.estado = EstadoOutbox.FALLIDO;
            this.proximoIntentoEn = null;
            return true;
        }
        this.proximoIntentoEn = proximoIntento;
        return false;
    }

    public void reintentar() {
        this.estado = EstadoOutbox.PENDIENTE;
        this.intentos = 0;
        this.proximoIntentoEn = null;
    }

    public Long getId() { return id; }
    public String getExchange() { return exchange; }
    public String getRoutingKey() { return routingKey; }
    public String getPayload() { return payload; }
    public String getTipo() { return tipo; }
    public String getAgregado() { return agregado; }
    public EstadoOutbox getEstado() { return estado; }
    public int getIntentos() { return intentos; }
    public String getUltimoError() { return ultimoError; }
    public Instant getCreadoEn() { return creadoEn; }
    public Instant getEnviadoEn() { return enviadoEn; }
    public Instant getProximoIntentoEn() { return proximoIntentoEn; }

    /** Solo para tests. */
    void setId(Long id) { this.id = id; }
    void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
}
