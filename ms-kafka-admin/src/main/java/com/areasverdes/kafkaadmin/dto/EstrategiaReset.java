package com.areasverdes.kafkaadmin.dto;

/**
 * Cómo reposicionar los offsets de un grupo: al inicio retenido, al final (saltar lo pendiente),
 * a un offset exacto ({@code valor} = número) o al primer mensaje desde un instante
 * ({@code valor} = epoch en milisegundos o fecha ISO-8601, p. ej. 2026-11-07T10:00:00Z).
 */
public enum EstrategiaReset {
    EARLIEST,
    LATEST,
    OFFSET,
    TIMESTAMP
}
