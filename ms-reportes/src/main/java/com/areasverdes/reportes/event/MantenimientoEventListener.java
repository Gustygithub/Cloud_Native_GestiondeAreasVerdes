package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.mensajeria.ConfirmacionManual;
import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import com.areasverdes.reportes.service.ReporteService;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Consumidores de los eventos de mantenimiento que publica ms-areas, con confirmación MANUAL
 * (ver {@link ConfirmacionManual}): cada mensaje termina en un basicAck o en un basicNack, nunca en nada.
 *
 * No hay usuario ni JWT en un mensaje de RabbitMQ: por eso se llama directo a
 * ReporteService (que no tiene @PreAuthorize ni lee el SecurityContext; los chequeos
 * de rol viven solo en ReporteController). Estos métodos no se exponen por REST.
 */
@Component
public class MantenimientoEventListener {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoEventListener.class);

    private final ReporteService reporteService;
    private final ConfirmacionManual confirmacion;
    /** Solo presente con el perfil "local" (demo de fallas transitorias). */
    private final Optional<SimuladorFalla> simuladorFalla;

    public MantenimientoEventListener(ReporteService reporteService, ConfirmacionManual confirmacion,
                                      Optional<SimuladorFalla> simuladorFalla) {
        this.reporteService = reporteService;
        this.confirmacion = confirmacion;
        this.simuladorFalla = simuladorFalla;
    }

    /**
     * Recibe mantenimiento.programado y mantenimiento.completado. Actualiza el estado de los
     * reportes asociados. cambiarEstadoLote es idempotente: si el mensaje se reentrega, el
     * resultado es el mismo.
     *
     * Estado desconocido → NACK sin reencolar (reintentar no lo arregla). Cualquier otra excepción
     * (BD caída...) es recuperable: sube al retry y, agotado, a la DLQ.
     */
    @RabbitListener(queues = RabbitNames.REPORTES_MANTENIMIENTO_QUEUE,
            containerFactory = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public void actualizarReportes(MantenimientoEvent evento, Channel channel,
                                   @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
        String cola = RabbitNames.REPORTES_MANTENIMIENTO_QUEUE;
        if (evento == null) {
            confirmacion.rechazar(channel, tag, cola, "mensaje sin cuerpo");
            return;
        }
        log.info("[RabbitMQ] {} recibió mantenimiento #{} en estado {} (reportes {})",
                cola, evento.mantenimientoId(), evento.estado(), evento.reporteIds());

        try {
            // Demo: falla transitoria antes de procesar → 3 reintentos → DLQ (solo perfil local).
            simuladorFalla.ifPresent(SimuladorFalla::fallarSiEstaActivo);

            if (evento.reporteIds() != null && !evento.reporteIds().isEmpty()) {
                String estado = evento.estado() == null ? "" : evento.estado();
                switch (estado) {
                    case "PROGRAMADO" -> reporteService.cambiarEstadoLote(
                            evento.reporteIds(), EstadoReporte.EN_MANTENIMIENTO, evento.mantenimientoId());
                    case "COMPLETADO" -> reporteService.cambiarEstadoLote(
                            evento.reporteIds(), EstadoReporte.RESUELTO, null);
                    default -> {
                        // Mensaje que nunca se podrá procesar: NACK sin reencolar → DLQ.
                        confirmacion.rechazar(channel, tag, cola, "Estado de mantenimiento no soportado: " + evento.estado());
                        return;
                    }
                }
            }
        } catch (RuntimeException e) {
            confirmacion.registrarFalloRecuperable(cola, tag, e);
            throw e;
        }
        confirmacion.confirmar(channel, tag, cola);
    }

    /** Recibe solo mantenimiento.completado. Simula el aviso a cada ciudadano afectado. */
    @RabbitListener(queues = RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE,
            containerFactory = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public void notificarCiudadanos(MantenimientoEvent evento, Channel channel,
                                    @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
        String cola = RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE;
        if (evento == null) {
            confirmacion.rechazar(channel, tag, cola, "mensaje sin cuerpo");
            return;
        }
        try {
            if (evento.reporteIds() != null && !evento.reporteIds().isEmpty()) {
                List<Reporte> reportes = reporteService.obtenerReportes(evento.reporteIds());
                for (Reporte reporte : reportes) {
                    String email = reporte.getCiudadano() != null
                            ? reporte.getCiudadano().getEmail()
                            : reporte.getCreadoPor();
                    log.info("[NOTIFICACIÓN] Reporte #{} resuelto, avisar a {}", reporte.getId(), email);
                }
            }
        } catch (RuntimeException e) {
            confirmacion.registrarFalloRecuperable(cola, tag, e);
            throw e;
        }
        confirmacion.confirmar(channel, tag, cola);
    }
}
