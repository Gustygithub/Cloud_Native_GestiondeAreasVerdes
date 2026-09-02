package com.pedidos360.reportes.client;

/** Se lanza cuando ms-areas no responde (tras reintentos) o el circuito está abierto → 503. */
public class ServicioNoDisponibleException extends RuntimeException {
    public ServicioNoDisponibleException(String mensaje) {
        super(mensaje);
    }
}
