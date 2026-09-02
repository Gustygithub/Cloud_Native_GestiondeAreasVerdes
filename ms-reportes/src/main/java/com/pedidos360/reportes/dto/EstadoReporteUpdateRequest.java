package com.pedidos360.reportes.dto;

import com.pedidos360.reportes.entity.EstadoReporte;
import jakarta.validation.constraints.NotNull;

public class EstadoReporteUpdateRequest {

    @NotNull
    private EstadoReporte estado;

    public EstadoReporte getEstado() {
        return estado;
    }

    public void setEstado(EstadoReporte estado) {
        this.estado = estado;
    }
}
