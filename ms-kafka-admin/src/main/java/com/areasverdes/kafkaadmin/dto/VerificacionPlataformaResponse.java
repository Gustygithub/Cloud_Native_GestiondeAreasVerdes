package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Verificación de todos los tópicos de la plataforma: {@code cumple} solo si todos cumplen el contrato. */
public record VerificacionPlataformaResponse(boolean cumple, List<VerificacionTopicoResponse> topicos) {
}
