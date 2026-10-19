package com.areasverdes.rabbitadmin.dto;

import java.util.Map;

public record QueueResponse(
        String name,
        boolean durable,
        String type,
        long messages,
        int consumers,
        String state,
        Map<String, Object> arguments,
        boolean protegida) {

    /** Arma la respuesta desde un objeto de la HTTP API de gestión ({@code /api/queues/{vhost}/{name}}). */
    @SuppressWarnings("unchecked")
    public static QueueResponse desdeGestion(Map<String, Object> cola, boolean protegida) {
        Map<String, Object> argumentos = cola.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        Object tipo = cola.get("type") != null ? cola.get("type") : argumentos.get("x-queue-type");
        return new QueueResponse(
                String.valueOf(cola.get("name")),
                Boolean.TRUE.equals(cola.get("durable")),
                tipo == null ? TipoCola.CLASSIC.valor() : tipo.toString(),
                cola.get("messages") instanceof Number n ? n.longValue() : 0L,
                cola.get("consumers") instanceof Number n ? n.intValue() : 0,
                cola.get("state") == null ? null : cola.get("state").toString(),
                argumentos,
                protegida);
    }
}
