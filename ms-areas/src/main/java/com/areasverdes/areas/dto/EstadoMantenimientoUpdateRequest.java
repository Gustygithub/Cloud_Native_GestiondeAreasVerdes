package com.areasverdes.areas.dto;

import com.areasverdes.areas.entity.EstadoMantenimiento;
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
