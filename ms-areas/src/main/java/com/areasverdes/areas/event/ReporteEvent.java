package com.areasverdes.areas.event;

import java.time.Instant;

/**
 * Evento de reporte que ms-reportes publica en el topic exchange "reportes.events".
 * Copia propia del contrato JSON (no se comparten clases): el converter lo deserializa
 * por el tipo del parámetro del @RabbitListener (TypePrecedence.INFERRED).
 */
public record ReporteEvent(
        Long reporteId,
        Long areaVerdeId,
        String areaVerdeNombre,
        String categoria,
        String estado,
        String ciudadanoEmail,
        Instant ocurridoEn) {
}
