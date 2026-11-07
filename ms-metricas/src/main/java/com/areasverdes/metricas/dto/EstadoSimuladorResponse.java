package com.areasverdes.metricas.dto;

import java.time.Instant;

/** Estado del simulador de eventos (GET /api/metricas/simulador). */
public record EstadoSimuladorResponse(boolean activo, int eventosPorSegundo, int duracionSegundos,
                                      Instant iniciadoEn, Instant finalizaEn, long eventosEnviados,
                                      long erroresDeEnvio, int maxEventosPorSegundo) {
}
