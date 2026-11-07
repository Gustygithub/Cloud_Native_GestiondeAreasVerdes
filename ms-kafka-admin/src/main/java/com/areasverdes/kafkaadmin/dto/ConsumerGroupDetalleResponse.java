package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Detalle de un consumer group: miembros con asignaciones, offsets y lag por partición, y lag total. */
public record ConsumerGroupDetalleResponse(String groupId, String estado, String coordinador, String estrategiaAsignacion,
                                           List<MiembroResponse> miembros, List<OffsetParticionResponse> offsets,
                                           long lagTotal) {
}
