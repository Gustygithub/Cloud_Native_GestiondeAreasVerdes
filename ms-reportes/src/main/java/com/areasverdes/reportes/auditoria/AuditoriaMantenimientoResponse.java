package com.areasverdes.reportes.auditoria;

import java.time.Instant;

public record AuditoriaMantenimientoResponse(
        Long id,
        String eventId,
        String tipo,
        Long mantenimientoId,
        Long areaVerdeId,
        String reporteIds,
        Instant occurredAt,
        Instant recibidoEn,
        int partition,
        long offset) {

    public static AuditoriaMantenimientoResponse from(AuditoriaMantenimiento a) {
        return new AuditoriaMantenimientoResponse(a.getId(), a.getEventId(), a.getTipo(), a.getMantenimientoId(),
                a.getAreaVerdeId(), a.getReporteIds(), a.getOccurredAt(), a.getRecibidoEn(),
                a.getPartition(), a.getOffset());
    }
}
