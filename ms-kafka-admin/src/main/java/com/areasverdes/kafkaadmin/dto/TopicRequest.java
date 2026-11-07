package com.areasverdes.kafkaadmin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.Map;

/**
 * Alta de un tópico. {@code configs} es opcional (solo claves permitidas, ver ReglasConfigTopico);
 * el factor de replicación debe estar entre 1 y la cantidad de brokers del clúster.
 */
public record TopicRequest(
        @NotBlank(message = "el nombre es obligatorio")
        @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO)
        String nombre,

        @NotNull(message = "la cantidad de particiones es obligatoria")
        @Min(value = 1, message = "debe ser al menos 1")
        @Max(value = 1000, message = "no puede superar 1000")
        Integer particiones,

        @NotNull(message = "el factor de replicación es obligatorio")
        @Min(value = 1, message = "debe ser al menos 1")
        @Max(value = Short.MAX_VALUE, message = "valor demasiado grande")
        Integer factorReplicacion,

        Map<String, String> configs) {

    public Map<String, String> configsEfectivas() {
        return configs == null ? Map.of() : configs;
    }
}
