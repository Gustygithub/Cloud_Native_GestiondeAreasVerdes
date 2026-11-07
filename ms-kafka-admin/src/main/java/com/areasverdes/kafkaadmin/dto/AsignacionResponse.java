package com.areasverdes.kafkaadmin.dto;

/** Una partición asignada a un miembro del grupo. */
public record AsignacionResponse(String topico, int particion) {
}
