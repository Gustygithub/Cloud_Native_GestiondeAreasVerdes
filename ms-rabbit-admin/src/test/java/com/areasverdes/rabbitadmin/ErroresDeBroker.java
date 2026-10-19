package com.areasverdes.rabbitadmin;

import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.impl.AMQImpl;
import org.springframework.amqp.AmqpIOException;

import java.io.IOException;

/** Reproduce lo que lanza Spring AMQP cuando el broker cierra el canal con un error (reply code). */
public final class ErroresDeBroker {

    private ErroresDeBroker() {
    }

    /** AmqpIOException → IOException → ShutdownSignalException(Channel.Close), como en un broker real. */
    public static AmqpIOException cierreDeCanal(int codigo, String texto) {
        ShutdownSignalException senal = new ShutdownSignalException(false, false,
                new AMQImpl.Channel.Close(codigo, texto, 50, 10), null);
        return new AmqpIOException(new IOException("channel error; protocol method: " + texto, senal));
    }
}
