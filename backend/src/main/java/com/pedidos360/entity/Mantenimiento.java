package com.pedidos360.entity;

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

    @OneToMany(mappedBy = "mantenimiento")
    private List<Reporte> reportes = new ArrayList<>();

    public Mantenimiento() {
    }

    public void asociarReporte(Reporte reporte) {
        reporte.setMantenimiento(this);
        reportes.add(reporte);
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

    public List<Reporte> getReportes() {
        return reportes;
    }

    public void setReportes(List<Reporte> reportes) {
        this.reportes = reportes;
    }
}
