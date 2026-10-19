package com.areasverdes.rabbitadmin.exception;

/** El broker rechazó la operación por el estado del recurso: PRECONDITION_FAILED (→ HTTP 409). */
public class ConflictoRabbitException extends RuntimeException {
    public ConflictoRabbitException(String mensaje) {
        super(mensaje);
    }
}
