package com.pedidos360.dto;

import com.pedidos360.entity.EstadoMantenimiento;
import com.pedidos360.entity.Mantenimiento;

import java.time.LocalDate;
import java.util.List;

public class MantenimientoResponse {

    private Long id;
    private Long areaVerdeId;
    private String areaVerdeNombre;
    private LocalDate fechaProgramada;
    private EstadoMantenimiento estado;
    private String responsable;
    private List<ReporteResumen> reportes;

    public static MantenimientoResponse from(Mantenimiento mantenimiento) {
        MantenimientoResponse response = new MantenimientoResponse();
        response.id = mantenimiento.getId();
        response.areaVerdeId = mantenimiento.getAreaVerde().getId();
        response.areaVerdeNombre = mantenimiento.getAreaVerde().getNombre();
        response.fechaProgramada = mantenimiento.getFechaProgramada();
        response.estado = mantenimiento.getEstado();
        response.responsable = mantenimiento.getResponsable();
        response.reportes = mantenimiento.getReportes().stream().map(reporte -> {
            ReporteResumen resumen = new ReporteResumen();
            resumen.id = reporte.getId();
            resumen.descripcion = reporte.getDescripcion();
            resumen.categoria = reporte.getCategoria().name();
            return resumen;
        }).toList();
        return response;
    }

    public Long getId() {
        return id;
    }

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public String getAreaVerdeNombre() {
        return areaVerdeNombre;
    }

    public LocalDate getFechaProgramada() {
        return fechaProgramada;
    }

    public EstadoMantenimiento getEstado() {
        return estado;
    }

    public String getResponsable() {
        return responsable;
    }

    public List<ReporteResumen> getReportes() {
        return reportes;
    }

    public static class ReporteResumen {
        private Long id;
        private String descripcion;
        private String categoria;

        public Long getId() {
            return id;
        }

        public String getDescripcion() {
            return descripcion;
        }

        public String getCategoria() {
            return categoria;
        }
    }
}
