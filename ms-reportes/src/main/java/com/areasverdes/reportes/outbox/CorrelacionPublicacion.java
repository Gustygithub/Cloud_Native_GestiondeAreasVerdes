package com.areasverdes.reportes.outbox;

import org.springframework.amqp.rabbit.connection.CorrelationData;

/**
 * CorrelationData con el destino de la publicación, para que los callbacks de confirm puedan
 * registrar a qué exchange/routing key corresponde cada ack o nack.
 */
public class CorrelacionPublicacion extends CorrelationData {

    private final String exchange;
    private final String routingKey;

    public CorrelacionPublicacion(String id, String exchange, String routingKey) {
        super(id);
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    public String getExchange() {
        return exchange;
    }

    public String getRoutingKey() {
        return routingKey;
    }
}
