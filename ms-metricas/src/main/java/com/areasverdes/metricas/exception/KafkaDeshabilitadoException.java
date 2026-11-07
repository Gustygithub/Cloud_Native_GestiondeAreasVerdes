package com.areasverdes.metricas.exception;

/** La integración con Kafka está deshabilitada (app.kafka.habilitado=false) (503). */
public class KafkaDeshabilitadoException extends RuntimeException {

    public KafkaDeshabilitadoException(String mensaje) {
        super(mensaje);
    }
}
