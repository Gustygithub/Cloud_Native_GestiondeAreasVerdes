package com.pedidos360.areas.dto;

import com.pedidos360.areas.entity.EstadoMantenimiento;
import jakarta.validation.constraints.NotNull;

public class EstadoMantenimientoUpdateRequest {

    @NotNull
    private EstadoMantenimiento estado;

    public EstadoMantenimiento getEstado() {
        return estado;
    }

    public void setEstado(EstadoMantenimiento estado) {
        this.estado = estado;
    }
}
