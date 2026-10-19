package com.areasverdes.rabbitadmin.dto;

import com.fasterxml.jackson.annotation.JsonValue;

public enum TipoCola {
    CLASSIC("classic"),
    QUORUM("quorum");

    private final String valor;

    TipoCola(String valor) {
        this.valor = valor;
    }

    /** Valor del argumento {@code x-queue-type} de RabbitMQ; también el que se ve en el JSON. */
    @JsonValue
    public String valor() {
        return valor;
    }
}
