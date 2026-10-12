package com.areasverdes.areas.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import org.hibernate.annotations.Formula;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Entity
@Table(name = "areas_verdes")
public class AreaVerde {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Column(nullable = false)
    private String nombre;

    @NotBlank
    @Column(nullable = false)
    private String ubicacion;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TipoAreaVerde tipo;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EstadoAreaVerde estado = EstadoAreaVerde.ACTIVA;

    /**
     * Reportes pendientes del área: se CALCULA al leer (conteo de ReportePendiente), no se guarda.
     * Como no es una columna, ningún save() de la entidad puede pisarlo con un valor viejo.
     * La API lo expone pero no deja escribirlo.
     */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @Formula("(select count(*) from reporte_pendiente rp where rp.area_verde_id = id)")
    private int reportesPendientes;

    public AreaVerde() {
    }

    public AreaVerde(String nombre, String ubicacion, TipoAreaVerde tipo) {
        this.nombre = nombre;
        this.ubicacion = ubicacion;
        this.tipo = tipo;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNombre() {
        return nombre;
    }

    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    public String getUbicacion() {
        return ubicacion;
    }

    public void setUbicacion(String ubicacion) {
        this.ubicacion = ubicacion;
    }

    public TipoAreaVerde getTipo() {
        return tipo;
    }

    public void setTipo(TipoAreaVerde tipo) {
        this.tipo = tipo;
    }

    public EstadoAreaVerde getEstado() {
        return estado;
    }

    public void setEstado(EstadoAreaVerde estado) {
        this.estado = estado;
    }

    public int getReportesPendientes() {
        return reportesPendientes;
    }
}
