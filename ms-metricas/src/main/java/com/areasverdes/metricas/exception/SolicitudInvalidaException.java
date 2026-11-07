package com.areasverdes.metricas.exception;

/** Parámetros de la solicitud fuera de rango o inválidos (400). */
public class SolicitudInvalidaException extends RuntimeException {

    public SolicitudInvalidaException(String mensaje) {
        super(mensaje);
    }
}
