package com.areasverdes.areas.service;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.*;
import com.areasverdes.areas.event.MantenimientoEvent;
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
    private final ApplicationEventPublisher eventPublisher;

    public MantenimientoService(MantenimientoRepository mantenimientoRepository,
                                 AreaVerdeRepository areaVerdeRepository,
                                 ApplicationEventPublisher eventPublisher) {
        this.mantenimientoRepository = mantenimientoRepository;
        this.areaVerdeRepository = areaVerdeRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Programa un mantenimiento y avisa (de forma asíncrona) que sus reportes deben pasar
     * a EN_MANTENIMIENTO.
     *
     * Consistencia: los cambios locales (mantenimiento + área) van en una transacción. El
     * evento se registra dentro de ella, pero MantenimientoEventRelay solo lo publica en
     * RabbitMQ DESPUÉS del commit; si hay rollback, no sale ningún mensaje. ms-reportes
     * aplica el cambio cuando consume el evento (consistencia eventual).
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

        eventPublisher.publishEvent(MantenimientoEvent.de(
                guardado.getId(), areaVerde.getId(), guardado.getReporteIds(), EstadoMantenimiento.PROGRAMADO));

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
     * publica (tras el commit) el evento mantenimiento.completado para que ms-reportes marque
     * los reportes como RESUELTO y se notifique a los ciudadanos.
     */
    @Transactional
    public Mantenimiento actualizarEstado(Long id, EstadoMantenimiento nuevoEstado) {
        Mantenimiento mantenimiento = obtenerMantenimiento(id);

        if (nuevoEstado == EstadoMantenimiento.COMPLETADO) {
            AreaVerde areaVerde = mantenimiento.getAreaVerde();
            areaVerde.setEstado(EstadoAreaVerde.ACTIVA);
            areaVerdeRepository.save(areaVerde);

            eventPublisher.publishEvent(MantenimientoEvent.de(
                    mantenimiento.getId(), areaVerde.getId(), mantenimiento.getReporteIds(), EstadoMantenimiento.COMPLETADO));
        }

        mantenimiento.setEstado(nuevoEstado);
        return mantenimientoRepository.save(mantenimiento);
    }
}
