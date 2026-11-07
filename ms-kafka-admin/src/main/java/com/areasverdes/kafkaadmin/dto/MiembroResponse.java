package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Un consumidor activo del grupo y las particiones que tiene asignadas. */
public record MiembroResponse(String memberId, String clientId, String host, List<AsignacionResponse> asignaciones) {
}
