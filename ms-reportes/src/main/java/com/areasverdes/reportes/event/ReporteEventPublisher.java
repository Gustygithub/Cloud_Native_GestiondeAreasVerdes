package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** Publica eventos de reportes en el topic exchange "reportes.events". */
@Component
public class ReporteEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public ReporteEventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void publicar(ReporteEvent evento) {
        String routingKey = evento.routingKey();
        rabbitTemplate.convertAndSend(RabbitNames.REPORTES_EVENTS_EXCHANGE, routingKey, evento);
        log.info("[PUB/SUB] Publicado {} (reporte #{})", routingKey, evento.reporteId());
    }
}
