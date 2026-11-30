package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.mensajeria.ConfirmacionManual;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Suscriptores de ms-reportes al topic exchange "reportes.events". Cada uno tiene su propia
 * cola: el mismo evento le llega a todos los que tengan un binding que coincida. Confirman cada
 * mensaje a mano (ver {@link ConfirmacionManual}).
 */
@Component
public class ReporteEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventListener.class);

    private final ConfirmacionManual confirmacion;

    public ReporteEventListener(ConfirmacionManual confirmacion) {
        this.confirmacion = confirmacion;
    }

    /** Binding "reporte.creado.poda": solo reportes nuevos de poda. */
    @RabbitListener(queues = RabbitNames.CUADRILLA_PODA_QUEUE,
            containerFactory = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public void avisarCuadrillaPoda(ReporteEvent evento, Channel channel,
                                    @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
        String cola = RabbitNames.CUADRILLA_PODA_QUEUE;
        if (evento == null || evento.reporteId() == null) {
            confirmacion.rechazar(channel, tag, cola, "evento sin reporteId");
            return;
        }
        log.info("[CUADRILLA PODA] Nuevo reporte #{} en {}", evento.reporteId(), evento.areaVerdeNombre());
        confirmacion.confirmar(channel, tag, cola);
    }

    /** Binding "reporte.#": registra todos los eventos de reportes con su routing key. */
    @RabbitListener(queues = RabbitNames.AUDITORIA_REPORTES_QUEUE,
            containerFactory = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public void auditar(ReporteEvent evento, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                        @Header(AmqpHeaders.RECEIVED_ROUTING_KEY) String routingKey) throws IOException {
        String cola = RabbitNames.AUDITORIA_REPORTES_QUEUE;
        if (evento == null || evento.reporteId() == null) {
            confirmacion.rechazar(channel, tag, cola, "evento sin reporteId");
            return;
        }
        log.info("[AUDITORÍA] {} reporte #{}", routingKey, evento.reporteId());
        confirmacion.confirmar(channel, tag, cola);
    }
}
