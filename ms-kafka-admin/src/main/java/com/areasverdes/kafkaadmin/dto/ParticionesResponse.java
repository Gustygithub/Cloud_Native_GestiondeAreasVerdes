package com.areasverdes.kafkaadmin.dto;

/**
 * Resultado de ampliar particiones. {@code dltAmpliada}: si el tópico tenía una DLT hermana
 * ({@code <nombre>.DLT}), se amplió en la misma operación al mismo total para que el
 * DeadLetterPublishingRecoverer conserve la partición; null si no había DLT o ya tenía suficientes.
 */
public record ParticionesResponse(String nombre, int particionesAnteriores, int particionesActuales, String dltAmpliada) {
}
