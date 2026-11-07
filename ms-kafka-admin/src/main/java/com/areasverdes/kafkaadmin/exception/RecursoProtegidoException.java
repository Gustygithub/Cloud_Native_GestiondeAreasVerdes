package com.areasverdes.kafkaadmin.exception;

/** Se intentó modificar un tópico interno de Kafka o uno de la plataforma (kafka-admin.protegidos) (→ HTTP 409). */
public class RecursoProtegidoException extends ConflictoKafkaException {
    public RecursoProtegidoException(String mensaje) {
        super(mensaje);
    }
}
