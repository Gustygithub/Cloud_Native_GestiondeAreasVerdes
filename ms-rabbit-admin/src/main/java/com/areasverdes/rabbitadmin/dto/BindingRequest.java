package com.areasverdes.rabbitadmin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Une una cola a un exchange. La routing key es obligatoria solo si el exchange es direct o topic. */
public record BindingRequest(
        @NotBlank(message = "la cola es obligatoria")
        @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE)
        String queue,

        @NotBlank(message = "el exchange es obligatorio")
        @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE)
        String exchange,

        @Pattern(regexp = ReglasNombre.PATRON_ROUTING_KEY, message = ReglasNombre.MENSAJE_ROUTING_KEY)
        String routingKey) {

    public String routingKeyEfectiva() {
        return routingKey == null ? "" : routingKey;
    }
}
