package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import com.areasverdes.reportes.service.ReporteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Consumidores de los eventos de mantenimiento que publica ms-areas.
 *
 * No hay usuario ni JWT en un mensaje de RabbitMQ: por eso se llama directo a
 * ReporteService (que no tiene @PreAuthorize ni lee el SecurityContext; los chequeos
 * de rol viven solo en ReporteController). Estos métodos no se exponen por REST.
 */
@Component
public class MantenimientoEventListener {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoEventListener.class);

    private final ReporteService reporteService;
    /** Solo presente con el perfil "local" (demo de fallas transitorias). */
    private final Optional<SimuladorFalla> simuladorFalla;

    public MantenimientoEventListener(ReporteService reporteService, Optional<SimuladorFalla> simuladorFalla) {
        this.reporteService = reporteService;
        this.simuladorFalla = simuladorFalla;
    }

    /**
     * Recibe mantenimiento.programado y mantenimiento.completado. Actualiza el estado de los
     * reportes asociados. cambiarEstadoLote es idempotente: si el mensaje se reentrega, el
     * resultado es el mismo.
     */
    @RabbitListener(queues = RabbitNames.REPORTES_MANTENIMIENTO_QUEUE)
    public void actualizarReportes(MantenimientoEvent evento) {
        log.info("[RabbitMQ] {} recibió mantenimiento #{} en estado {} (reportes {})",
                RabbitNames.REPORTES_MANTENIMIENTO_QUEUE, evento.mantenimientoId(), evento.estado(), evento.reporteIds());

        // Demo: falla transitoria antes de procesar → 3 reintentos → DLQ (solo perfil local).
        simuladorFalla.ifPresent(SimuladorFalla::fallarSiEstaActivo);

        if (evento.reporteIds() == null || evento.reporteIds().isEmpty()) {
            return;
        }

        switch (evento.estado() == null ? "" : evento.estado()) {
            case "PROGRAMADO" -> reporteService.cambiarEstadoLote(
                    evento.reporteIds(), EstadoReporte.EN_MANTENIMIENTO, evento.mantenimientoId());
            case "COMPLETADO" -> reporteService.cambiarEstadoLote(
                    evento.reporteIds(), EstadoReporte.RESUELTO, null);
            // Mensaje que nunca se podrá procesar: se rechaza sin reencolar → termina en la DLQ.
            default -> throw new AmqpRejectAndDontRequeueException(
                    "Estado de mantenimiento no soportado: " + evento.estado());
        }
    }

    /** Recibe solo mantenimiento.completado. Simula el aviso a cada ciudadano afectado. */
    @RabbitListener(queues = RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE)
    public void notificarCiudadanos(MantenimientoEvent evento) {
        if (evento.reporteIds() == null || evento.reporteIds().isEmpty()) {
            return;
        }
        List<Reporte> reportes = reporteService.obtenerReportes(evento.reporteIds());
        for (Reporte reporte : reportes) {
            String email = reporte.getCiudadano() != null
                    ? reporte.getCiudadano().getEmail()
                    : reporte.getCreadoPor();
            log.info("[NOTIFICACIÓN] Reporte #{} resuelto, avisar a {}", reporte.getId(), email);
        }
    }
}
