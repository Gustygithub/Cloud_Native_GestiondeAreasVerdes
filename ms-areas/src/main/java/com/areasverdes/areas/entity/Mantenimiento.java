package com.areasverdes.areas.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "mantenimientos")
public class Mantenimiento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "area_verde_id", nullable = false)
    @NotNull
    private AreaVerde areaVerde;

    @NotNull
    @Column(nullable = false)
    private LocalDate fechaProgramada;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EstadoMantenimiento estado = EstadoMantenimiento.PROGRAMADO;

    private String responsable;

    /**
     * IDs de los reportes (que viven en ms-reportes) que este mantenimiento resuelve.
     * No es una relación JPA: es una referencia cross-service.
     */
    @ElementCollection
    @CollectionTable(name = "mantenimiento_reportes", joinColumns = @JoinColumn(name = "mantenimiento_id"))
    @Column(name = "reporte_id")
    private List<Long> reporteIds = new ArrayList<>();

    public Mantenimiento() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public AreaVerde getAreaVerde() {
        return areaVerde;
    }

    public void setAreaVerde(AreaVerde areaVerde) {
        this.areaVerde = areaVerde;
    }

    public LocalDate getFechaProgramada() {
        return fechaProgramada;
    }

    public void setFechaProgramada(LocalDate fechaProgramada) {
        this.fechaProgramada = fechaProgramada;
    }

    public EstadoMantenimiento getEstado() {
        return estado;
    }

    public void setEstado(EstadoMantenimiento estado) {
        this.estado = estado;
    }

    public String getResponsable() {
        return responsable;
    }

    public void setResponsable(String responsable) {
        this.responsable = responsable;
    }

    public List<Long> getReporteIds() {
        return reporteIds;
    }

    public void setReporteIds(List<Long> reporteIds) {
        this.reporteIds = reporteIds;
    }
}
