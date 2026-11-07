package com.areasverdes.metricas.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Snapshot global de las métricas en tiempo real (GET /api/metricas y dato del evento SSE 'metricas').
 * Incluye el detalle por área con la misma forma que los snapshots del tópico compactado.
 * <p>
 * Con varias instancias del grupo metricas-tiempo-real, los contadores de eventos (procesados, por minuto,
 * por tipo, duplicados) y los agregados globales son de ESTA instancia (de las particiones que tiene asignadas).
 * La lista {@code areas} en cambio es la vista global por área: combina la parte propia con el último snapshot
 * publicado por la instancia dueña de la otra parte (tópico compactado).
 */
public record MetricasGlobalesResponse(
        long totalEventosProcesados,
        long eventosDuplicadosDescartados,
        /** Eventos procesados en la ventana deslizante de los últimos 60 s. */
        long eventosPorMinuto,
        long eventosReportes,
        long eventosMantenimientos,
        Map<String, Long> eventosPorTipo,
        long reportesTotales,
        Map<String, Long> reportesPorEstado,
        Map<String, Long> reportesPorCategoria,
        Map<Long, Long> reportesPorArea,
        long mantenimientosProgramados,
        long mantenimientosEnCurso,
        long mantenimientosCompletados,
        Double tiempoPromedioResolucionSegundos,
        /**
         * Mensajes de los tópicos .DLT que rechazó ESTE grupo (metricas-tiempo-real; también los que no traen
         * el header de grupo). No se suman las copias que dejan otros grupos del mismo tópico.
         */
        long eventosDlt,
        /** Mensajes leídos de los tópicos .DLT por grupo consumidor de origen (todos los grupos). */
        Map<String, Long> eventosDltPorGrupo,
        List<MensajeDlt> ultimosMensajesDlt,
        UltimoEvento ultimoEvento,
        List<MetricasAreaSnapshot> areas,
        Instant actualizadoEn) {
}
