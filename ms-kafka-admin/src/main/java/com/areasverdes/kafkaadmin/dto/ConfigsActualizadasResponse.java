package com.areasverdes.kafkaadmin.dto;

import java.util.List;
import java.util.Map;

/** Resultado del PATCH de configs: claves fijadas (SET) y claves devueltas a su valor por defecto (DELETE). */
public record ConfigsActualizadasResponse(String topico, Map<String, String> aplicadas, List<String> restablecidas) {
}
