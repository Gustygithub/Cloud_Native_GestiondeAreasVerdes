package com.pedidos360.dto;

import com.pedidos360.entity.EstadoMantenimiento;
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
