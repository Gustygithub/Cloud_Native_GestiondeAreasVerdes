package com.areasverdes.reportes.service;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.repository.CiudadanoRepository;
import com.areasverdes.reportes.repository.ReporteRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ReporteService {

    private final ReporteRepository reporteRepository;
    private final CiudadanoRepository ciudadanoRepository;
    private final AreasClient areasClient;

    public ReporteService(ReporteRepository reporteRepository,
                           CiudadanoRepository ciudadanoRepository,
                           AreasClient areasClient) {
        this.reporteRepository = reporteRepository;
        this.ciudadanoRepository = ciudadanoRepository;
        this.areasClient = areasClient;
    }

    @Transactional
    public Reporte crearReporte(ReporteRequest request, String email, String nombre) {
        // Valida contra ms-areas que el área exista y toma su nombre (snapshot).
        AreaVerdeDto area = areasClient.obtenerArea(request.getAreaVerdeId());

        Ciudadano ciudadano = ciudadanoRepository.findByEmail(email)
                .orElseGet(() -> ciudadanoRepository.save(new Ciudadano(nombre, email, null)));

        Reporte reporte = new Reporte();
        reporte.setAreaVerdeId(area.id());
        reporte.setAreaVerdeNombre(area.nombre());
        reporte.setCiudadano(ciudadano);
        reporte.setDescripcion(request.getDescripcion());
        reporte.setCategoria(request.getCategoria());
        reporte.setCreadoPor(email);

        return reporteRepository.save(reporte);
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
        reporte.setEstado(nuevoEstado);
        return reporteRepository.save(reporte);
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
        for (Reporte reporte : reportes) {
            reporte.setEstado(nuevoEstado);
            if (mantenimientoId != null) {
                reporte.setMantenimientoId(mantenimientoId);
            }
        }
        return reporteRepository.saveAll(reportes);
    }
}
