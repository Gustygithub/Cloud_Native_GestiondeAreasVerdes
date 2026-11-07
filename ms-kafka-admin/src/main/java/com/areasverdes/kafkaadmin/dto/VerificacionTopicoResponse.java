package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Resultado de comparar un tópico de la plataforma con su especificación (kafka-admin.plataforma). */
public record VerificacionTopicoResponse(String nombre, boolean existe, boolean cumple,
                                         List<DiferenciaContratoResponse> diferencias) {
}
