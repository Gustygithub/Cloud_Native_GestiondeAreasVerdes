package com.areasverdes.metricas.dto;

import java.time.Instant;
import java.util.Map;

/** Métricas de un área (GET /api/metricas/areas). */
public record MetricasAreaResponse(
        Long areaVerdeId,
        String areaNombre,
        long reportesTotales,
        Map<String, Long> reportesPorEstado,
        Map<String, Long> reportesPorCategoria,
        long mantenimientosProgramados,
        long mantenimientosEnCurso,
        long mantenimientosCompletados,
        Double tiempoPromedioResolucionSegundos,
        long eventosProcesados,
        Instant actualizadoEn) {
}
