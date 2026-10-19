package com.areasverdes.rabbitadmin.dto;

import java.util.Map;

public record BindingResponse(String queue, String exchange, String routingKey, boolean protegido) {

    public static BindingResponse desdeGestion(Map<String, Object> binding, boolean protegido) {
        Object routingKey = binding.get("routing_key");
        return new BindingResponse(
                String.valueOf(binding.get("destination")),
                String.valueOf(binding.get("source")),
                routingKey == null ? "" : routingKey.toString(),
                protegido);
    }
}
