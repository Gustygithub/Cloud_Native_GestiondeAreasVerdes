package com.areasverdes.kafkaadmin.exception;

/** El estado del recurso impide la operación: tópico ya existente, grupo con miembros activos... (→ HTTP 409). */
public class ConflictoKafkaException extends RuntimeException {
    public ConflictoKafkaException(String mensaje) {
        super(mensaje);
    }
}
