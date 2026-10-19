package com.areasverdes.rabbitadmin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Alta de una cola. {@code durable} (por defecto true) y {@code type} (por defecto classic) son
 * opcionales; el resto de los argumentos solo se envían al broker si vienen informados.
 */
public record QueueRequest(
        @NotBlank(message = "el nombre es obligatorio")
        @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE)
        String name,

        Boolean durable,

        TipoCola type,

        @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE)
        String deadLetterExchange,

        @Size(max = 255, message = "no puede superar los 255 caracteres")
        @Pattern(regexp = ReglasNombre.PATRON_ROUTING_KEY, message = ReglasNombre.MENSAJE_ROUTING_KEY)
        String deadLetterRoutingKey,

        @Positive(message = "debe ser mayor que 0 (milisegundos)")
        Long ttlMs,

        @Positive(message = "debe ser mayor que 0 (cantidad de mensajes)")
        Long maxLength) {

    public boolean esDurable() {
        return durable == null || durable;
    }

    public TipoCola tipoEfectivo() {
        return type == null ? TipoCola.CLASSIC : type;
    }
}
