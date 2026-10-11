package com.areasverdes.reportes.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Callbacks del ACK DEL PRODUCTOR (publisher confirms + returns) que se registran en el RabbitTemplate.
 *
 * - confirm: el broker confirma (ack) o rechaza (nack) cada publicación que lleva CorrelationData.
 *   Las publicaciones sin CorrelationData (p. ej. el pedido RPC) llegan con null y se ignoran.
 * - return: con mandatory=true, un mensaje que no coincide con ninguna cola vuelve al productor.
 *   RabbitMQ manda primero el return y DESPUÉS el ack, así que ese ack no se registra como éxito.
 */
public final class CallbacksPublicacion {

    private static final Logger log = LoggerFactory.getLogger(CallbacksPublicacion.class);

    private CallbacksPublicacion() {
    }

    public static RabbitTemplate.ConfirmCallback confirm() {
        return (correlationData, ack, causa) -> {
            if (!(correlationData instanceof CorrelacionPublicacion c)) {
                return;
            }
            if (!ack) {
                log.warn("[CONFIRM] Broker RECHAZÓ {} (id {}): {}", c.getRoutingKey(), c.getId(), causa);
            } else if (c.getReturned() == null) {
                log.info("[CONFIRM] Broker confirmó {} (id {})", c.getRoutingKey(), c.getId());
            }
        };
    }

    public static RabbitTemplate.ReturnsCallback returns() {
        return returned -> log.warn("[RETURN] Mensaje no enrutable {}/{}: {}",
                returned.getExchange(), returned.getRoutingKey(), returned.getReplyText());
    }
}
