package com.areasverdes.reportes.mensajeria;

import java.time.Instant;
import java.util.List;

/** Foto del estado de las colas y de las alertas activas. */
public record EstadoMensajeria(
        Instant revisadoEn,
        boolean brokerDisponible,
        List<EstadoCola> colas,
        List<String> alertas) {
}
