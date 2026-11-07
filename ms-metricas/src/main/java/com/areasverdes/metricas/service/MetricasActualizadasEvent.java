package com.areasverdes.metricas.service;

/**
 * Evento interno de Spring (no de Kafka): avisa que cambiaron las métricas de un área.
 * Lo escuchan el publicador de snapshots (tópico compactado) y el stream SSE.
 */
public record MetricasActualizadasEvent(Long areaVerdeId) {
}
