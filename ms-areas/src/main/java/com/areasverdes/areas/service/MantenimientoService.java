package com.areasverdes.areas.service;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.*;
import com.areasverdes.areas.event.MantenimientoEvent;
import com.areasverdes.areas.event.MantenimientoEventPublisher;
import com.areasverdes.areas.messaging.kafka.MantenimientoKafkaEvent;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.MantenimientoRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class MantenimientoService {

    private final MantenimientoRepository mantenimientoRepository;
    private final AreaVerdeRepository areaVerdeRepository;
    private final MantenimientoEventPublisher eventPublisher;
    /** Eventos de dominio para el stream Kafka: MantenimientoKafkaProducer los guarda en el
     *  outbox de Kafka dentro de la transacción y KafkaOutboxRelay los publica tras el commit. */
    private final ApplicationEventPublisher eventosDeDominio;

    public MantenimientoService(MantenimientoRepository mantenimientoRepository,
                                 AreaVerdeRepository areaVerdeRepository,
                                 MantenimientoEventPublisher eventPublisher,
                                 ApplicationEventPublisher eventosDeDominio) {
        this.mantenimientoRepository = mantenimientoRepository;
        this.areaVerdeRepository = areaVerdeRepository;
        this.eventPublisher = eventPublisher;
        this.eventosDeDominio = eventosDeDominio;
    }

    /**
     * Programa un mantenimiento y avisa (de forma asíncrona) que sus reportes deben pasar
     * a EN_MANTENIMIENTO.
     *
     * Consistencia (Transactional Outbox): el evento se guarda en el outbox en la MISMA transacción
     * que el mantenimiento y el área. Si hay rollback, el evento desaparece con ella; si confirma,
     * OutboxRelay lo publica y lo reintenta hasta que el broker lo confirme (aunque RabbitMQ esté caído
     * en ese momento). ms-reportes aplica el cambio al consumirlo (consistencia eventual).
     *
     * Además se emite MANTENIMIENTO_PROGRAMADO al stream Kafka (auditoría), solo después del commit.
     */
    @Transactional
    public Mantenimiento programarMantenimiento(MantenimientoRequest request) {
        AreaVerde areaVerde = areaVerdeRepository.findById(request.getAreaVerdeId())
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + request.getAreaVerdeId()));

        if (areaVerde.getEstado() == EstadoAreaVerde.EN_MANTENIMIENTO) {
            throw new AreaEnMantenimientoException(areaVerde.getNombre());
        }

        Mantenimiento mantenimiento = new Mantenimiento();
        mantenimiento.setAreaVerde(areaVerde);
        mantenimiento.setFechaProgramada(request.getFechaProgramada());
        mantenimiento.setResponsable(request.getResponsable());
        mantenimiento.setReporteIds(request.getReporteIds());

        areaVerde.setEstado(EstadoAreaVerde.EN_MANTENIMIENTO);
        areaVerdeRepository.save(areaVerde);
        Mantenimiento guardado = mantenimientoRepository.save(mantenimiento);

        eventPublisher.publicar(MantenimientoEvent.de(
                guardado.getId(), areaVerde.getId(), guardado.getReporteIds(), EstadoMantenimiento.PROGRAMADO));
        eventosDeDominio.publishEvent(MantenimientoKafkaEvent.de(MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO, guardado));

        return guardado;
    }

    public List<Mantenimiento> listarTodos() {
        return mantenimientoRepository.findAll();
    }

    public Mantenimiento obtenerMantenimiento(Long id) {
        return mantenimientoRepository.findById(id).orElseThrow(() -> new MantenimientoNotFoundException(id));
    }

    /**
     * Actualiza el estado de un mantenimiento. Al COMPLETARLO, el área vuelve a ACTIVA y se
     * registra en el outbox el evento mantenimiento.completado para que ms-reportes marque
     * los reportes como RESUELTO y se notifique a los ciudadanos.
     *
     * Stream Kafka (auditoría): PROGRAMADO -> EN_CURSO emite MANTENIMIENTO_INICIADO y el paso a
     * COMPLETADO (desde otro estado) emite MANTENIMIENTO_COMPLETADO. Las transiciones hacia atrás
     * o sin cambio no emiten nada. El evento se guarda en el outbox de Kafka en esta transacción.
     */
    @Transactional
    public Mantenimiento actualizarEstado(Long id, EstadoMantenimiento nuevoEstado) {
        Mantenimiento mantenimiento = obtenerMantenimiento(id);
        EstadoMantenimiento estadoAnterior = mantenimiento.getEstado();

        if (nuevoEstado == EstadoMantenimiento.COMPLETADO) {
            AreaVerde areaVerde = mantenimiento.getAreaVerde();
            areaVerde.setEstado(EstadoAreaVerde.ACTIVA);
            areaVerdeRepository.save(areaVerde);

            eventPublisher.publicar(MantenimientoEvent.de(
                    mantenimiento.getId(), areaVerde.getId(), mantenimiento.getReporteIds(), EstadoMantenimiento.COMPLETADO));
        }

        mantenimiento.setEstado(nuevoEstado);
        Mantenimiento guardado = mantenimientoRepository.save(mantenimiento);

        // Solo transiciones hacia adelante: COMPLETADO -> EN_CURSO no reabre el mantenimiento en el
        // stream (el área ya quedó ACTIVA y ms-metricas lo volvería a contar como en curso).
        if (nuevoEstado == EstadoMantenimiento.EN_CURSO && estadoAnterior == EstadoMantenimiento.PROGRAMADO) {
            eventosDeDominio.publishEvent(MantenimientoKafkaEvent.de(MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO, mantenimiento));
        } else if (nuevoEstado == EstadoMantenimiento.COMPLETADO && estadoAnterior != EstadoMantenimiento.COMPLETADO) {
            eventosDeDominio.publishEvent(MantenimientoKafkaEvent.de(MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO, mantenimiento));
        }
        return guardado;
    }
}
