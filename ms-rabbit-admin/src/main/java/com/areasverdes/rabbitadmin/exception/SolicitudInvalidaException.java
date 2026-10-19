package com.areasverdes.rabbitadmin.exception;

/** La solicitud es sintácticamente válida pero incumple una regla de negocio (→ HTTP 400). */
public class SolicitudInvalidaException extends RuntimeException {
    public SolicitudInvalidaException(String mensaje) {
        super(mensaje);
    }
}
