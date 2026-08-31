package com.pedidos360.dto;

import com.pedidos360.entity.CategoriaReporte;
import com.pedidos360.entity.EstadoReporte;
import com.pedidos360.entity.Reporte;

import java.time.Instant;

public class ReporteResponse {

    private Long id;
    private Long areaVerdeId;
    private String areaVerdeNombre;
    private String ciudadanoNombre;
    private String ciudadanoEmail;
    private String descripcion;
    private CategoriaReporte categoria;
    private EstadoReporte estado;
    private Instant fechaCreacion;
    private String creadoPor;
    private Long mantenimientoId;

    public static ReporteResponse from(Reporte reporte) {
        ReporteResponse response = new ReporteResponse();
        response.id = reporte.getId();
        response.areaVerdeId = reporte.getAreaVerde().getId();
        response.areaVerdeNombre = reporte.getAreaVerde().getNombre();
        response.ciudadanoNombre = reporte.getCiudadano().getNombre();
        response.ciudadanoEmail = reporte.getCiudadano().getEmail();
        response.descripcion = reporte.getDescripcion();
        response.categoria = reporte.getCategoria();
        response.estado = reporte.getEstado();
        response.fechaCreacion = reporte.getFechaCreacion();
        response.creadoPor = reporte.getCreadoPor();
        response.mantenimientoId = reporte.getMantenimiento() != null ? reporte.getMantenimiento().getId() : null;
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

    public String getCiudadanoNombre() {
        return ciudadanoNombre;
    }

    public String getCiudadanoEmail() {
        return ciudadanoEmail;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public CategoriaReporte getCategoria() {
        return categoria;
    }

    public EstadoReporte getEstado() {
        return estado;
    }

    public Instant getFechaCreacion() {
        return fechaCreacion;
    }

    public String getCreadoPor() {
        return creadoPor;
    }

    public Long getMantenimientoId() {
        return mantenimientoId;
    }
}
