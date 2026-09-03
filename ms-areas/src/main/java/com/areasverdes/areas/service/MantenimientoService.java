package com.areasverdes.areas.service;

import com.areasverdes.areas.client.ReportesClient;
import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.*;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.MantenimientoRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class MantenimientoService {

    private final MantenimientoRepository mantenimientoRepository;
    private final AreaVerdeRepository areaVerdeRepository;
    private final ReportesClient reportesClient;

    public MantenimientoService(MantenimientoRepository mantenimientoRepository,
                                 AreaVerdeRepository areaVerdeRepository,
                                 ReportesClient reportesClient) {
        this.mantenimientoRepository = mantenimientoRepository;
        this.areaVerdeRepository = areaVerdeRepository;
        this.reportesClient = reportesClient;
    }

    /**
     * Programa un mantenimiento y marca los reportes asociados como EN_MANTENIMIENTO
     * (esos reportes viven en ms-reportes → llamada resiliente).
     *
     * Consistencia: todo corre dentro de una transacción. Se guardan primero los cambios
     * locales (mantenimiento + área) y al final se llama a ms-reportes; si esa llamada
     * falla tras los reintentos, se lanza una excepción y la transacción hace rollback,
     * dejando todo como estaba. No queda estado a medias.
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

        // Llamada cross-service (resiliente e idempotente). Si falla → rollback de todo lo anterior.
        reportesClient.cambiarEstadoLote(
                request.getReporteIds(), EstadoReporteRemoto.EN_MANTENIMIENTO, guardado.getId());

        return guardado;
    }

    public List<Mantenimiento> listarTodos() {
        return mantenimientoRepository.findAll();
    }

    public Mantenimiento obtenerMantenimiento(Long id) {
        return mantenimientoRepository.findById(id).orElseThrow(() -> new MantenimientoNotFoundException(id));
    }

    /**
     * Actualiza el estado de un mantenimiento. Al COMPLETARLO, primero se marcan los
     * reportes como RESUELTO en ms-reportes (orden "remoto primero"): solo si esa
     * llamada tiene éxito se aplican los cambios locales (área ACTIVA + mantenimiento
     * COMPLETADO). Si la llamada falla, nada local cambia y se responde 503.
     */
    @Transactional
    public Mantenimiento actualizarEstado(Long id, EstadoMantenimiento nuevoEstado) {
        Mantenimiento mantenimiento = obtenerMantenimiento(id);

        if (nuevoEstado == EstadoMantenimiento.COMPLETADO) {
            reportesClient.cambiarEstadoLote(
                    mantenimiento.getReporteIds(), EstadoReporteRemoto.RESUELTO, null);

            AreaVerde areaVerde = mantenimiento.getAreaVerde();
            areaVerde.setEstado(EstadoAreaVerde.ACTIVA);
            areaVerdeRepository.save(areaVerde);
        }

        mantenimiento.setEstado(nuevoEstado);
        return mantenimientoRepository.save(mantenimiento);
    }

    /** Nombres de estado de reporte tal como los entiende ms-reportes (contrato cross-service). */
    private static final class EstadoReporteRemoto {
        static final String EN_MANTENIMIENTO = "EN_MANTENIMIENTO";
        static final String RESUELTO = "RESUELTO";
    }
}
