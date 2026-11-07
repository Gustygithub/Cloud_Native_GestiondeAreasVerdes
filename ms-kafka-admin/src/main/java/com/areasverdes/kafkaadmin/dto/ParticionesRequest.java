package com.areasverdes.kafkaadmin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Nuevo TOTAL de particiones del tópico (debe ser mayor al actual: Kafka no permite reducirlas).
 * Ojo: con key = areaVerdeId, agregar particiones cambia a qué partición va cada área.
 */
public record ParticionesRequest(
        @NotNull(message = "el total de particiones es obligatorio")
        @Min(value = 1, message = "debe ser al menos 1")
        @Max(value = 1000, message = "no puede superar 1000")
        Integer total) {
}
