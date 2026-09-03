package com.areasverdes.reportes.dto;

import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;

import java.time.Instant;

/** Mismo contrato JSON que consumía el frontend en el monolito (no cambia). */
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
        response.areaVerdeId = reporte.getAreaVerdeId();
        response.areaVerdeNombre = reporte.getAreaVerdeNombre();
        response.ciudadanoNombre = reporte.getCiudadano().getNombre();
        response.ciudadanoEmail = reporte.getCiudadano().getEmail();
        response.descripcion = reporte.getDescripcion();
        response.categoria = reporte.getCategoria();
        response.estado = reporte.getEstado();
        response.fechaCreacion = reporte.getFechaCreacion();
        response.creadoPor = reporte.getCreadoPor();
        response.mantenimientoId = reporte.getMantenimientoId();
        return response;
    }

    public Long getId() { return id; }
    public Long getAreaVerdeId() { return areaVerdeId; }
    public String getAreaVerdeNombre() { return areaVerdeNombre; }
    public String getCiudadanoNombre() { return ciudadanoNombre; }
    public String getCiudadanoEmail() { return ciudadanoEmail; }
    public String getDescripcion() { return descripcion; }
    public CategoriaReporte getCategoria() { return categoria; }
    public EstadoReporte getEstado() { return estado; }
    public Instant getFechaCreacion() { return fechaCreacion; }
    public String getCreadoPor() { return creadoPor; }
    public Long getMantenimientoId() { return mantenimientoId; }
}
