package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/** Detalle de un tópico: particiones con líder/réplicas/ISR/offsets y configs (no-default + las clave). */
public record TopicDetalleResponse(String nombre, String topicId, boolean interno, boolean protegido,
                                   int particiones, int factorReplicacion, long mensajesTotales,
                                   List<ParticionResponse> detalleParticiones, List<ConfigResponse> configs) {
}
