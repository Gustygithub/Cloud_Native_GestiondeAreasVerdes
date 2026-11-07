package com.areasverdes.kafkaadmin.dto;

/** Consumer group en un listado: estado (STABLE, EMPTY, ...), miembros activos y lag total. */
public record ConsumerGroupResumenResponse(String groupId, String estado, int miembros, long lagTotal) {
}
