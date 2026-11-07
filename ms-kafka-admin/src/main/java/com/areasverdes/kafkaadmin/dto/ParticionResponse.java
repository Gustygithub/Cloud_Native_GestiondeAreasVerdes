package com.areasverdes.kafkaadmin.dto;

import java.util.List;

/**
 * Una partición del tópico: {@code lider} es null si no tiene líder (todas sus réplicas caídas).
 * {@code mensajes} = offsetFin - offsetInicio (mensajes retenidos hoy en la partición).
 */
public record ParticionResponse(int particion, Integer lider, List<Integer> replicas, List<Integer> isr,
                                long offsetInicio, long offsetFin, long mensajes) {
}
