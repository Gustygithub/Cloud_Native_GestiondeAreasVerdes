package com.areasverdes.metricas.dto;

/** Respuesta de POST /api/metricas/simulador/invalido: qué se publicó y dónde debería terminar. */
public record MensajeInvalidoResponse(String tipo, String topico, String key, String contenido,
                                      String topicoDltEsperado, String mensaje) {
}
