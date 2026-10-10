package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * Suscriptores de ms-reportes al topic exchange "reportes.events". Cada uno tiene su propia
 * cola: el mismo evento le llega a todos los que tengan un binding que coincida.
 */
@Component
public class ReporteEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventListener.class);

    /** Binding "reporte.creado.poda": solo reportes nuevos de poda. */
    @RabbitListener(queues = RabbitNames.CUADRILLA_PODA_QUEUE)
    public void avisarCuadrillaPoda(ReporteEvent evento) {
        log.info("[CUADRILLA PODA] Nuevo reporte #{} en {}", evento.reporteId(), evento.areaVerdeNombre());
    }

    /** Binding "reporte.#": registra todos los eventos de reportes con su routing key. */
    @RabbitListener(queues = RabbitNames.AUDITORIA_REPORTES_QUEUE)
    public void auditar(ReporteEvent evento, @Header(AmqpHeaders.RECEIVED_ROUTING_KEY) String routingKey) {
        log.info("[AUDITORÍA] {} reporte #{}", routingKey, evento.reporteId());
    }
}
