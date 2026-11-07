package com.areasverdes.kafkaadmin.exception;

/** La solicitud es sintácticamente válida pero incumple una regla de negocio o del broker (→ HTTP 400). */
public class SolicitudInvalidaException extends RuntimeException {
    public SolicitudInvalidaException(String mensaje) {
        super(mensaje);
    }
}
