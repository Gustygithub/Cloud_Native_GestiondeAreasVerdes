package com.areasverdes.rabbitadmin.exception;

/** La cola, el exchange o el binding no existe en el broker (→ HTTP 404). */
public class RecursoNoEncontradoException extends RuntimeException {
    public RecursoNoEncontradoException(String mensaje) {
        super(mensaje);
    }
}
