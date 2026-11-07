package com.areasverdes.kafkaadmin.dto;

/**
 * Progreso del grupo en una partición: {@code offsetComprometido} (último commit del grupo),
 * {@code logEndOffset} (siguiente offset a escribir) y {@code lag} = logEndOffset - offsetComprometido.
 */
public record OffsetParticionResponse(String topico, int particion, long offsetComprometido, long logEndOffset, long lag) {
}
