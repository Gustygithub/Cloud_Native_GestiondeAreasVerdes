package com.areasverdes.areas.client;

/** Se lanza cuando ms-reportes no responde (tras reintentos) o el circuito está abierto → 503. */
public class ServicioNoDisponibleException extends RuntimeException {
    public ServicioNoDisponibleException(String mensaje) {
        super(mensaje);
    }
}
