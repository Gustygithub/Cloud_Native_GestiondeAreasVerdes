package com.areasverdes.kafkaadmin.exception;

/** El tópico, la partición o el consumer group no existe en el clúster (→ HTTP 404). */
public class RecursoNoEncontradoException extends RuntimeException {
    public RecursoNoEncontradoException(String mensaje) {
        super(mensaje);
    }
}
