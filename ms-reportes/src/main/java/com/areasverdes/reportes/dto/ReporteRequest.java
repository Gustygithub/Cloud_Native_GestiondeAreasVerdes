package com.areasverdes.reportes.dto;

import com.areasverdes.reportes.entity.CategoriaReporte;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public class ReporteRequest {

    @NotNull
    private Long areaVerdeId;

    @NotBlank
    private String descripcion;

    @NotNull
    private CategoriaReporte categoria;

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public void setAreaVerdeId(Long areaVerdeId) {
        this.areaVerdeId = areaVerdeId;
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
}
