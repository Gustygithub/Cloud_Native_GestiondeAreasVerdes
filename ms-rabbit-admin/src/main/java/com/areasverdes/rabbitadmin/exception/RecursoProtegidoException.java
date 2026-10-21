package com.areasverdes.rabbitadmin.exception;

/** Se intentó tocar un recurso de la topología del sistema (rabbit-admin.protegidos) (→ HTTP 409). */
public class RecursoProtegidoException extends ConflictoRabbitException {
    public RecursoProtegidoException(String mensaje) {
        super(mensaje);
    }
}
