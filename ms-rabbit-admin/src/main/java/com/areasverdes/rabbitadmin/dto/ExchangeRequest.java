package com.areasverdes.rabbitadmin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ExchangeRequest(
        @NotBlank(message = "el nombre es obligatorio")
        @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE)
        String name,

        @NotNull(message = "el tipo es obligatorio (direct, topic, fanout o headers)")
        TipoExchange type,

        Boolean durable) {

    public boolean esDurable() {
        return durable == null || durable;
    }
}
