package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.service.ReportesPendientesService;
import com.areasverdes.areas.service.ReportesPendientesService.Resultado;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * Suscriptor de ms-areas al topic exchange "reportes.events". Su cola tiene dos bindings
 * ("reporte.creado.*" y "reporte.resuelto.*"); la routing key recibida dice qué hacer.
 * Es idempotente: reentregar el mismo evento no cambia el resultado.
 */
@Component
public class ReporteEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventListener.class);

    private final ReportesPendientesService reportesPendientesService;

    public ReporteEventListener(ReportesPendientesService reportesPendientesService) {
        this.reportesPendientesService = reportesPendientesService;
    }

    @RabbitListener(queues = RabbitNames.AREAS_REPORTES_QUEUE)
    public void alRecibirEventoDeReporte(ReporteEvent evento, @Header(AmqpHeaders.RECEIVED_ROUTING_KEY) String routingKey) {
        if (routingKey.startsWith(RabbitNames.RK_CREADO_PREFIJO)) {
            alCrearse(evento);
        } else if (routingKey.startsWith(RabbitNames.RK_RESUELTO_PREFIJO)) {
            alResolverse(evento);
        } else {
            throw new AmqpRejectAndDontRequeueException("Routing key no soportada en "
                    + RabbitNames.AREAS_REPORTES_QUEUE + ": " + routingKey);
        }
    }

    private void alCrearse(ReporteEvent evento) {
        Resultado r;
        try {
            r = reportesPendientesService.registrarCreado(evento.reporteId(), evento.areaVerdeId());
        } catch (EntityNotFoundException e) {
            // Reintentar no lo va a arreglar: se rechaza sin reencolar → termina en la DLQ del panel.
            throw new AmqpRejectAndDontRequeueException("Reporte #" + evento.reporteId() + ": " + e.getMessage(), e);
        }
        if (r.aplicado()) {
            logPendientes(evento, r);
        } else {
            log.info("[PUB/SUB] Evento duplicado ignorado (reporte #{})", evento.reporteId());
        }
    }

    private void alResolverse(ReporteEvent evento) {
        Resultado r = reportesPendientesService.registrarResuelto(evento.reporteId(), evento.areaVerdeId());
        if (r.aplicado()) {
            logPendientes(evento, r);
        } else {
            log.info("[PUB/SUB] Resolución ignorada: el reporte #{} no estaba pendiente", evento.reporteId());
        }
    }

    private static void logPendientes(ReporteEvent evento, Resultado r) {
        log.info("[PUB/SUB] {}: área #{} ahora tiene {} reportes pendientes",
                RabbitNames.AREAS_REPORTES_QUEUE, evento.areaVerdeId(), r.pendientes());
    }
}
