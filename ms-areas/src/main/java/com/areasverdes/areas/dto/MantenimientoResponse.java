package com.areasverdes.areas.dto;

import com.areasverdes.areas.entity.EstadoMantenimiento;
import com.areasverdes.areas.entity.Mantenimiento;

import java.time.LocalDate;
import java.util.List;

/**
 * Contrato JSON compatible con el frontend. La lista "reportes" contiene los IDs de los
 * reportes asociados (que viven en ms-reportes); el frontend usa su cantidad.
 */
public class MantenimientoResponse {

    private Long id;
    private Long areaVerdeId;
    private String areaVerdeNombre;
    private LocalDate fechaProgramada;
    private EstadoMantenimiento estado;
    private String responsable;
    private List<ReporteRef> reportes;

    public static MantenimientoResponse from(Mantenimiento mantenimiento) {
        MantenimientoResponse response = new MantenimientoResponse();
        response.id = mantenimiento.getId();
        response.areaVerdeId = mantenimiento.getAreaVerde().getId();
        response.areaVerdeNombre = mantenimiento.getAreaVerde().getNombre();
        response.fechaProgramada = mantenimiento.getFechaProgramada();
        response.estado = mantenimiento.getEstado();
        response.responsable = mantenimiento.getResponsable();
        response.reportes = mantenimiento.getReporteIds().stream().map(ReporteRef::new).toList();
        return response;
    }

    public Long getId() { return id; }
    public Long getAreaVerdeId() { return areaVerdeId; }
    public String getAreaVerdeNombre() { return areaVerdeNombre; }
    public LocalDate getFechaProgramada() { return fechaProgramada; }
    public EstadoMantenimiento getEstado() { return estado; }
    public String getResponsable() { return responsable; }
    public List<ReporteRef> getReportes() { return reportes; }

    public static class ReporteRef {
        private final Long id;

        public ReporteRef(Long id) {
            this.id = id;
        }

        public Long getId() {
            return id;
        }
    }
}
