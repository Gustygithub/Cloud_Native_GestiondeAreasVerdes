package com.pedidos360.service;

import com.pedidos360.dto.ReporteRequest;
import com.pedidos360.entity.AreaVerde;
import com.pedidos360.entity.Ciudadano;
import com.pedidos360.entity.EstadoReporte;
import com.pedidos360.entity.Reporte;
import com.pedidos360.repository.AreaVerdeRepository;
import com.pedidos360.repository.CiudadanoRepository;
import com.pedidos360.repository.ReporteRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ReporteService {

    private final ReporteRepository reporteRepository;
    private final AreaVerdeRepository areaVerdeRepository;
    private final CiudadanoRepository ciudadanoRepository;

    public ReporteService(ReporteRepository reporteRepository,
                           AreaVerdeRepository areaVerdeRepository,
                           CiudadanoRepository ciudadanoRepository) {
        this.reporteRepository = reporteRepository;
        this.areaVerdeRepository = areaVerdeRepository;
        this.ciudadanoRepository = ciudadanoRepository;
    }

    @Transactional
    public Reporte crearReporte(ReporteRequest request, String email, String nombre) {
        AreaVerde areaVerde = areaVerdeRepository.findById(request.getAreaVerdeId())
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + request.getAreaVerdeId()));

        Ciudadano ciudadano = ciudadanoRepository.findByEmail(email)
                .orElseGet(() -> ciudadanoRepository.save(new Ciudadano(nombre, email, null)));

        Reporte reporte = new Reporte();
        reporte.setAreaVerde(areaVerde);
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

    public Reporte obtenerReporte(Long id) {
        return reporteRepository.findById(id).orElseThrow(() -> new ReporteNotFoundException(id));
    }

    @Transactional
    public Reporte actualizarEstado(Long id, EstadoReporte nuevoEstado) {
        Reporte reporte = obtenerReporte(id);
        reporte.setEstado(nuevoEstado);
        return reporteRepository.save(reporte);
    }
}
