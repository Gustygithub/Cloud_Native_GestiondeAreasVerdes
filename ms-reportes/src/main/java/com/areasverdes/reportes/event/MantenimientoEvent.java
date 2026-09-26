package com.areasverdes.reportes.event;

import java.time.Instant;
import java.util.List;

/**
 * Evento de mantenimiento publicado por ms-areas en RabbitMQ. Es una copia propia del
 * contrato JSON (no se comparten clases entre microservicios): el converter lo
 * deserializa por el tipo del parámetro del @RabbitListener (TypePrecedence.INFERRED).
 *
 * @param estado PROGRAMADO o COMPLETADO (nombre del estado del mantenimiento en ms-areas).
 */
public record MantenimientoEvent(
        Long mantenimientoId,
        Long areaVerdeId,
        List<Long> reporteIds,
        String estado,
        Instant ocurridoEn) {
}
