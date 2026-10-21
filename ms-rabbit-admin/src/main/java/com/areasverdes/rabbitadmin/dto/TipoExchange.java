package com.areasverdes.rabbitadmin.dto;

import com.fasterxml.jackson.annotation.JsonValue;

public enum TipoExchange {
    DIRECT("direct"),
    TOPIC("topic"),
    FANOUT("fanout"),
    HEADERS("headers");

    private final String valor;

    TipoExchange(String valor) {
        this.valor = valor;
    }

    @JsonValue
    public String valor() {
        return valor;
    }

    /** direct y topic enrutan por routing key, así que un binding sin ella no tiene sentido. */
    public boolean requiereRoutingKey() {
        return this == DIRECT || this == TOPIC;
    }
}
