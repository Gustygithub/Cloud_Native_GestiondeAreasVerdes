package com.areasverdes.reportes.service;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.ValidadorArea;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.event.ReporteEvent;
import com.areasverdes.reportes.event.ReporteEventPublisher;
import com.areasverdes.reportes.messaging.kafka.ReporteKafkaEvent;
import com.areasverdes.reportes.repository.CiudadanoRepository;
import com.areasverdes.reportes.repository.ReporteRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReporteService {

    private final ReporteRepository reporteRepository;
    private final CiudadanoRepository ciudadanoRepository;
    /** RPC sobre RabbitMQ o HTTP, según app.areas.consulta-modo (ver ValidadorAreaConfig). */
    private final ValidadorArea validadorArea;
    /** Eventos de dominio: se guardan en el outbox en la misma transacción (Transactional Outbox). */
    private final ReporteEventPublisher eventPublisher;
    /**
     * Stream de Kafka (areasverdes.reportes.eventos): se publica un ReporteKafkaEvent como
     * ApplicationEvent dentro de la transacción y ReporteKafkaEventRelay lo envía tras el commit.
     * Es independiente del outbox de RabbitMQ.
     */
    private final ApplicationEventPublisher applicationEvents;

    public ReporteService(ReporteRepository reporteRepository,
                           CiudadanoRepository ciudadanoRepository,
                           ValidadorArea validadorArea,
                           ReporteEventPublisher eventPublisher,
                           ApplicationEventPublisher applicationEvents) {
        this.reporteRepository = reporteRepository;
        this.ciudadanoRepository = ciudadanoRepository;
        this.validadorArea = validadorArea;
        this.eventPublisher = eventPublisher;
        this.applicationEvents = applicationEvents;
    }

    @Transactional
    public Reporte crearReporte(ReporteRequest request, String email, String nombre) {
        // Valida contra ms-areas que el área exista y toma su nombre (snapshot).
        AreaVerdeDto area = validadorArea.obtenerArea(request.getAreaVerdeId());

        Ciudadano ciudadano = ciudadanoRepository.findByEmail(email)
                .orElseGet(() -> ciudadanoRepository.save(new Ciudadano(nombre, email, null)));

        Reporte reporte = new Reporte();
        reporte.setAreaVerdeId(area.id());
        reporte.setAreaVerdeNombre(area.nombre());
        reporte.setCiudadano(ciudadano);
        reporte.setDescripcion(request.getDescripcion());
        reporte.setCategoria(request.getCategoria());
        reporte.setCreadoPor(email);

        Reporte guardado = reporteRepository.save(reporte);
        // reporte.creado.<categoria>: queda en el outbox con el reporte; OutboxRelay lo envía tras el commit.
        eventPublisher.publicar(ReporteEvent.de(guardado));
        // Kafka: REPORTE_CREADO (sale después del commit).
        applicationEvents.publishEvent(ReporteKafkaEvent.creado(guardado));
        return guardado;
    }

    public List<Reporte> listarTodos() {
        return reporteRepository.findAll();
    }

    public List<Reporte> listarPorCiudadano(String email) {
        return reporteRepository.findByCiudadanoEmail(email);
    }

    /** Reportes por IDs; los que no existen se omiten. Lo usa el consumidor de notificaciones. */
    public List<Reporte> obtenerReportes(List<Long> ids) {
        return reporteRepository.findByIdIn(ids);
    }

    public Reporte obtenerReporte(Long id) {
        return reporteRepository.findById(id).orElseThrow(() -> new ReporteNotFoundException(id));
    }

    @Transactional
    public Reporte actualizarEstado(Long id, EstadoReporte nuevoEstado) {
        Reporte reporte = obtenerReporte(id);
        EstadoReporte estadoAnterior = reporte.getEstado();
        boolean pasaAResuelto = esTransicionAResuelto(reporte, nuevoEstado);
        reporte.setEstado(nuevoEstado);
        Reporte guardado = reporteRepository.save(reporte);
        if (pasaAResuelto) {
            eventPublisher.publicar(ReporteEvent.de(guardado));
        }
        publicarCambioEstadoKafka(guardado, estadoAnterior);
        return guardado;
    }

    /**
     * Cambio de estado EN LOTE. Lo invoca el consumidor RabbitMQ (MantenimientoEventListener)
     * al recibir los eventos de mantenimiento programado/completado de ms-areas; también
     * sigue disponible por REST en PATCH /api/reportes/estado.
     * Es idempotente: aplicar el mismo estado dos veces produce el mismo resultado, así que
     * es seguro reintentarlo. Ignora IDs inexistentes (no falla el lote completo).
     *
     * @param mantenimientoId si viene, se asocia a los reportes; si es null, no se toca.
     */
    @Transactional
    public List<Reporte> cambiarEstadoLote(List<Long> reporteIds, EstadoReporte nuevoEstado, Long mantenimientoId) {
        List<Reporte> reportes = reporteRepository.findByIdIn(reporteIds);
        List<Reporte> resueltosAhora = new ArrayList<>();
        Map<Reporte, EstadoReporte> estadosAnteriores = new LinkedHashMap<>();
        for (Reporte reporte : reportes) {
            estadosAnteriores.put(reporte, reporte.getEstado());
            if (esTransicionAResuelto(reporte, nuevoEstado)) {
                resueltosAhora.add(reporte);
            }
            reporte.setEstado(nuevoEstado);
            if (mantenimientoId != null) {
                reporte.setMantenimientoId(mantenimientoId);
            }
        }
        List<Reporte> guardados = reporteRepository.saveAll(reportes);
        // reporte.resuelto.<categoria>: uno por reporte que RECIÉN pasó a RESUELTO. Si el mensaje
        // de mantenimiento se reentrega (idempotente), los que ya estaban resueltos no se republican.
        resueltosAhora.forEach(r -> eventPublisher.publicar(ReporteEvent.de(r)));
        // Kafka: REPORTE_ESTADO_CAMBIADO por cada reporte cuyo estado realmente cambió (una
        // reentrega del mismo mantenimiento no genera eventos repetidos).
        estadosAnteriores.forEach(this::publicarCambioEstadoKafka);
        return guardados;
    }

    /** REPORTE_ESTADO_CAMBIADO solo si el estado cambió (aplicar el mismo estado no es un cambio). */
    private void publicarCambioEstadoKafka(Reporte reporte, EstadoReporte estadoAnterior) {
        if (reporte.getEstado() != estadoAnterior) {
            applicationEvents.publishEvent(ReporteKafkaEvent.estadoCambiado(reporte, estadoAnterior));
        }
    }

    private static boolean esTransicionAResuelto(Reporte reporte, EstadoReporte nuevoEstado) {
        return nuevoEstado == EstadoReporte.RESUELTO && reporte.getEstado() != EstadoReporte.RESUELTO;
    }
}
