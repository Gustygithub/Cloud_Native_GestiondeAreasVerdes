package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.service.ReportesPendientesService;
import com.areasverdes.areas.service.ReportesPendientesService.Resultado;
import com.rabbitmq.client.Channel;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Suscriptor de ms-areas al topic exchange "reportes.events". Su cola tiene dos bindings
 * ("reporte.creado.*" y "reporte.resuelto.*"); la routing key recibida dice qué hacer.
 * Es idempotente: reentregar el mismo evento no cambia el resultado.
 *
 * Confirma cada mensaje a mano (ver {@link ConfirmacionManual}): datos inválidos o área inexistente
 * → NACK sin reencolar (DLQ); cualquier otra excepción (BD caída...) sube al retry y, agotado, a la DLQ.
 */
@Component
public class ReporteEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventListener.class);

    private final ReportesPendientesService reportesPendientesService;
    private final ConfirmacionManual confirmacion;

    public ReporteEventListener(ReportesPendientesService reportesPendientesService, ConfirmacionManual confirmacion) {
        this.reportesPendientesService = reportesPendientesService;
        this.confirmacion = confirmacion;
    }

    @RabbitListener(queues = RabbitNames.AREAS_REPORTES_QUEUE,
            containerFactory = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public void alRecibirEventoDeReporte(ReporteEvent evento, Channel channel,
                                         @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                                         @Header(AmqpHeaders.RECEIVED_ROUTING_KEY) String routingKey) throws IOException {
        String cola = RabbitNames.AREAS_REPORTES_QUEUE;
        if (evento == null || evento.reporteId() == null || evento.areaVerdeId() == null) {
            confirmacion.rechazar(channel, tag, cola, "evento incompleto (sin reporteId o areaVerdeId)");
            return;
        }
        boolean creado = routingKey.startsWith(RabbitNames.RK_CREADO_PREFIJO);
        if (!creado && !routingKey.startsWith(RabbitNames.RK_RESUELTO_PREFIJO)) {
            confirmacion.rechazar(channel, tag, cola, "Routing key no soportada en " + cola + ": " + routingKey);
            return;
        }

        try {
            if (creado) {
                alCrearse(evento);
            } else {
                alResolverse(evento);
            }
        } catch (EntityNotFoundException e) {
            // Reintentar no lo va a arreglar: NACK sin reencolar → DLQ.
            confirmacion.rechazar(channel, tag, cola, "Reporte #" + evento.reporteId() + ": " + e.getMessage());
            return;
        } catch (RuntimeException e) {
            confirmacion.registrarFalloRecuperable(cola, tag, e);
            throw e;
        }
        confirmacion.confirmar(channel, tag, cola);
    }

    private void alCrearse(ReporteEvent evento) {
        Resultado r = reportesPendientesService.registrarCreado(evento.reporteId(), evento.areaVerdeId());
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
