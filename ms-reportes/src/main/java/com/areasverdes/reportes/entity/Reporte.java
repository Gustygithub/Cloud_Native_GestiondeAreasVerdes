package com.areasverdes.reportes.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

@Entity
@Table(name = "reportes")
public class Reporte {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "ciudadano_id", nullable = false)
    @NotNull
    private Ciudadano ciudadano;

    /**
     * Referencia al área verde que vive en ms-areas (no es una FK JPA, es un ID cross-service).
     * Se guarda también el nombre como snapshot para no depender de ms-areas al listar.
     */
    @NotNull
    @Column(name = "area_verde_id", nullable = false)
    private Long areaVerdeId;

    @Column(name = "area_verde_nombre")
    private String areaVerdeNombre;

    @NotBlank
    @Column(nullable = false, length = 1000)
    private String descripcion;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CategoriaReporte categoria;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EstadoReporte estado = EstadoReporte.PENDIENTE;

    @Column(nullable = false, updatable = false)
    private Instant fechaCreacion = Instant.now();

    /** Email (claim del token de Azure AD) del ciudadano que creó el reporte. */
    private String creadoPor;

    /** ID del mantenimiento (en ms-areas) que resuelve este reporte, si hay uno asociado. */
    @Column(name = "mantenimiento_id")
    private Long mantenimientoId;

    public Reporte() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Ciudadano getCiudadano() {
        return ciudadano;
    }

    public void setCiudadano(Ciudadano ciudadano) {
        this.ciudadano = ciudadano;
    }

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public void setAreaVerdeId(Long areaVerdeId) {
        this.areaVerdeId = areaVerdeId;
    }

    public String getAreaVerdeNombre() {
        return areaVerdeNombre;
    }

    public void setAreaVerdeNombre(String areaVerdeNombre) {
        this.areaVerdeNombre = areaVerdeNombre;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public void setDescripcion(String descripcion) {
        this.descripcion = descripcion;
    }

    public CategoriaReporte getCategoria() {
        return categoria;
    }

    public void setCategoria(CategoriaReporte categoria) {
        this.categoria = categoria;
    }

    public EstadoReporte getEstado() {
        return estado;
    }

    public void setEstado(EstadoReporte estado) {
        this.estado = estado;
    }

    public Instant getFechaCreacion() {
        return fechaCreacion;
    }

    public void setFechaCreacion(Instant fechaCreacion) {
        this.fechaCreacion = fechaCreacion;
    }

    public String getCreadoPor() {
        return creadoPor;
    }

    public void setCreadoPor(String creadoPor) {
        this.creadoPor = creadoPor;
    }

    public Long getMantenimientoId() {
        return mantenimientoId;
    }

    public void setMantenimientoId(Long mantenimientoId) {
        this.mantenimientoId = mantenimientoId;
    }
}
