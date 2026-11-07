package com.areasverdes.metricas.dto;

import java.time.Instant;

/** Último evento procesado (de cualquier tópico), para mostrar en el panel en vivo. */
public record UltimoEvento(String eventId, String tipo, String topico, Long areaVerdeId,
                           String origen, Instant occurredAt, Instant procesadoEn) {
}
