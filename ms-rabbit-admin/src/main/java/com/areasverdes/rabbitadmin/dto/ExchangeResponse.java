package com.areasverdes.rabbitadmin.dto;

import java.util.Map;

public record ExchangeResponse(String name, String type, boolean durable, boolean protegido) {

    public static ExchangeResponse desdeGestion(Map<String, Object> exchange, boolean protegido) {
        return new ExchangeResponse(
                String.valueOf(exchange.get("name")),
                String.valueOf(exchange.get("type")),
                Boolean.TRUE.equals(exchange.get("durable")),
                protegido);
    }
}
