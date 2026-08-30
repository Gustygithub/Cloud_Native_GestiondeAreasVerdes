package com.pedidos360.dto;

import com.pedidos360.entity.EstadoPedido;
import jakarta.validation.constraints.NotNull;

public class EstadoUpdateRequest {

    @NotNull
    private EstadoPedido estado;

    public EstadoPedido getEstado() {
        return estado;
    }

    public void setEstado(EstadoPedido estado) {
        this.estado = estado;
    }
}
