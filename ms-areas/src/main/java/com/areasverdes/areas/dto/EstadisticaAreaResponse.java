package com.areasverdes.areas.dto;

import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.entity.EstadisticaArea;

import java.time.Instant;

/**
 * Estadística histórica de un área (alimentada por el stream Kafka de reportes).
 * Si todavía no llegó ningún evento del área, los totales son 0 y las fechas null.
 */
public record EstadisticaAreaResponse(
        Long areaVerdeId,
        String areaNombre,
        long reportesRecibidosTotal,
        long reportesResueltosTotal,
        Instant ultimoReporteEn,
        String ultimoEventoId,
        Instant actualizadoEn) {

    public static EstadisticaAreaResponse de(AreaVerde area, EstadisticaArea estadistica) {
        if (estadistica == null) {
            return new EstadisticaAreaResponse(area.getId(), area.getNombre(), 0, 0, null, null, null);
        }
        return new EstadisticaAreaResponse(area.getId(), area.getNombre(),
                estadistica.getReportesRecibidosTotal(), estadistica.getReportesResueltosTotal(),
                estadistica.getUltimoReporteEn(), estadistica.getUltimoEventoId(), estadistica.getActualizadoEn());
    }
}
