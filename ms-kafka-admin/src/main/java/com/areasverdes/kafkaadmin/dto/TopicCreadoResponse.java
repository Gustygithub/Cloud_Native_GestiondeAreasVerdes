package com.areasverdes.kafkaadmin.dto;

import java.util.Map;

/** Tópico recién creado con las configs que se le aplicaron explícitamente. */
public record TopicCreadoResponse(String nombre, int particiones, int factorReplicacion, Map<String, String> configs) {
}
