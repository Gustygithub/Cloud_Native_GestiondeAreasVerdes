package com.pedidos360.service;

import com.pedidos360.dto.MantenimientoRequest;
import com.pedidos360.entity.*;
import com.pedidos360.repository.AreaVerdeRepository;
import com.pedidos360.repository.MantenimientoRepository;
import com.pedidos360.repository.ReporteRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class MantenimientoService {

    private final MantenimientoRepository mantenimientoRepository;
    private final AreaVerdeRepository areaVerdeRepository;
    private final ReporteRepository reporteRepository;

    public MantenimientoService(MantenimientoRepository mantenimientoRepository,
                                 AreaVerdeRepository areaVerdeRepository,
                                 ReporteRepository reporteRepository) {
        this.mantenimientoRepository = mantenimientoRepository;
        this.areaVerdeRepository = areaVerdeRepository;
        this.reporteRepository = reporteRepository;
    }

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

        for (Long reporteId : request.getReporteIds()) {
            Reporte reporte = reporteRepository.findById(reporteId)
                    .orElseThrow(() -> new EntityNotFoundException("Reporte no encontrado: " + reporteId));
            mantenimiento.asociarReporte(reporte);
            reporte.setEstado(EstadoReporte.EN_MANTENIMIENTO);
            reporteRepository.save(reporte);
        }

        areaVerde.setEstado(EstadoAreaVerde.EN_MANTENIMIENTO);
        areaVerdeRepository.save(areaVerde);

        return mantenimientoRepository.save(mantenimiento);
    }

    public List<Mantenimiento> listarTodos() {
        return mantenimientoRepository.findAll();
    }

    public Mantenimiento obtenerMantenimiento(Long id) {
        return mantenimientoRepository.findById(id).orElseThrow(() -> new MantenimientoNotFoundException(id));
    }

    @Transactional
    public Mantenimiento actualizarEstado(Long id, EstadoMantenimiento nuevoEstado) {
        Mantenimiento mantenimiento = obtenerMantenimiento(id);
        mantenimiento.setEstado(nuevoEstado);

        if (nuevoEstado == EstadoMantenimiento.COMPLETADO) {
            for (Reporte reporte : mantenimiento.getReportes()) {
                reporte.setEstado(EstadoReporte.RESUELTO);
                reporteRepository.save(reporte);
            }
            AreaVerde areaVerde = mantenimiento.getAreaVerde();
            areaVerde.setEstado(EstadoAreaVerde.ACTIVA);
            areaVerdeRepository.save(areaVerde);
        }

        return mantenimientoRepository.save(mantenimiento);
    }
}
