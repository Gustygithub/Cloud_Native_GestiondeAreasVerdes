package com.areasverdes.metricas.simulador;

/** Un evento sintético listo para publicar: tópico, key (areaVerdeId) y payload del contrato. */
public record EventoSimulado(String topico, String key, Object payload) {
}
