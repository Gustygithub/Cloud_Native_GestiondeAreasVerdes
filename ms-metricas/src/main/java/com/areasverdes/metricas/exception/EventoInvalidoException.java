package com.areasverdes.metricas.exception;

/**
 * El payload del evento de Kafka no cumple el contrato (campos obligatorios, tipo desconocido, etc.).
 * Extiende IllegalArgumentException y está registrada como NO reintentable: reintentar no lo arregla,
 * así que el DefaultErrorHandler lo manda directo al DLT.
 */
public class EventoInvalidoException extends IllegalArgumentException {

    public EventoInvalidoException(String mensaje) {
        super(mensaje);
    }
}
