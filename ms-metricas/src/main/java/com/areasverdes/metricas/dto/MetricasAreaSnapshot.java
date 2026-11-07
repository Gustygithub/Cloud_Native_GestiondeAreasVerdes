package com.areasverdes.metricas.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Último estado de las métricas de un área. Se publica en el tópico compactado
 * {@code areasverdes.metricas.area} con key = areaVerdeId: la compactación conserva solo
 * el snapshot más reciente por área, así un consumidor nuevo reconstruye el estado leyendo el tópico.
 */
public record MetricasAreaSnapshot(
        Long areaVerdeId,
        String areaNombre,
        long reportesTotales,
        Map<String, Long> reportesPorEstado,
        Map<String, Long> reportesPorCategoria,
        long mantenimientosEnCurso,
        long mantenimientosCompletados,
        Double tiempoPromedioResolucionSegundos,
        Instant actualizadoEn) {
}
