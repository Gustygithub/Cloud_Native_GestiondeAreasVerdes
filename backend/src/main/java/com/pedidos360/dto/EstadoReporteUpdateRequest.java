package com.pedidos360.dto;

import com.pedidos360.entity.EstadoReporte;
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
