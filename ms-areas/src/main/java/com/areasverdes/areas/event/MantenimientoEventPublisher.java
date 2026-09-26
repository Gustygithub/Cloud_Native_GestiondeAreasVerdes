package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** Publica eventos de mantenimiento en el DirectExchange de RabbitMQ. */
@Component
public class MantenimientoEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public MantenimientoEventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void publicar(MantenimientoEvent evento) {
        String routingKey = evento.routingKey();
        rabbitTemplate.convertAndSend(RabbitNames.MANTENIMIENTO_EXCHANGE, routingKey, evento);
        log.info("[RabbitMQ] Publicado en '{}' con routing key '{}': mantenimiento #{} (área #{}, reportes {})",
                RabbitNames.MANTENIMIENTO_EXCHANGE, routingKey,
                evento.mantenimientoId(), evento.areaVerdeId(), evento.reporteIds());
    }
}
