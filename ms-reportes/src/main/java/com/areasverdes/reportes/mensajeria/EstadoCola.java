package com.areasverdes.reportes.mensajeria;

/**
 * @param tipo   "trabajo" o "dlq"
 * @param existe false si la cola todavía no está declarada en el broker
 */
public record EstadoCola(String nombre, String tipo, long mensajes, int consumidores, boolean existe) {
}
