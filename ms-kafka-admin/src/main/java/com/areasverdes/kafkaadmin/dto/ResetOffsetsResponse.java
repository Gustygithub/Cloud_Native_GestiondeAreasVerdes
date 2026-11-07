package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Resultado del reset de offsets. */
public record ResetOffsetsResponse(String groupId, String topico, EstrategiaReset estrategia, List<OffsetReseteadoResponse> particiones) {
}
