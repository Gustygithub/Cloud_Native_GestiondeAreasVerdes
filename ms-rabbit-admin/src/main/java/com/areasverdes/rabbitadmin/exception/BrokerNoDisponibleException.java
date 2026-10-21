package com.areasverdes.rabbitadmin.exception;

/** RabbitMQ (AMQP o su API de gestión) no responde o rechazó las credenciales (→ HTTP 503). */
public class BrokerNoDisponibleException extends RuntimeException {
    public BrokerNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
