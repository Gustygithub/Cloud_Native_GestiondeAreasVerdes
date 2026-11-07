package com.areasverdes.kafkaadmin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Reposicionar los offsets de un grupo vacío en todas las particiones de un tópico. */
public record ResetOffsetsRequest(
        @NotBlank(message = "el tópico es obligatorio")
        @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO)
        String topico,

        @NotNull(message = "la estrategia es obligatoria (EARLIEST, LATEST, OFFSET o TIMESTAMP)")
        EstrategiaReset estrategia,

        /** Obligatorio con OFFSET (número >= 0) y TIMESTAMP (epoch ms o ISO-8601); se ignora en los demás. */
        String valor,

        /**
         * true para posicionar un grupo que todavía no existe (lo crea al comprometer los offsets).
         * Por defecto false: un groupId desconocido responde 404 en vez de crear un grupo fantasma
         * por un error de tipeo.
         */
        Boolean crearSiNoExiste) {

    public boolean permiteCrearGrupo() {
        return Boolean.TRUE.equals(crearSiNoExiste);
    }
}
