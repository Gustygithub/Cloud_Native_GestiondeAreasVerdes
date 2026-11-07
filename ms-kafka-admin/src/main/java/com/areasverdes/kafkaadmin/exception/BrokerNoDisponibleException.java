package com.areasverdes.kafkaadmin.exception;

/** El clúster Kafka no responde dentro del timeout del AdminClient (→ HTTP 503). */
public class BrokerNoDisponibleException extends RuntimeException {
    public BrokerNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
