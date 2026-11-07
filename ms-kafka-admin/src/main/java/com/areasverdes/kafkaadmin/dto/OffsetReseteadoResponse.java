package com.areasverdes.kafkaadmin.dto;

/** Offset de una partición antes y después del reset ({@code offsetAnterior} null si el grupo no tenía commit). */
public record OffsetReseteadoResponse(int particion, Long offsetAnterior, long offsetNuevo) {
}
