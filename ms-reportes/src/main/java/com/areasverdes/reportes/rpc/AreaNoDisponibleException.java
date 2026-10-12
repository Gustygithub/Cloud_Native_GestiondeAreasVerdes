package com.areasverdes.reportes.rpc;

/** El área existe pero no admite reportes (→ 409). Con la regla actual de ms-areas no ocurre. */
public class AreaNoDisponibleException extends RuntimeException {
    public AreaNoDisponibleException(String mensaje) {
        super(mensaje);
    }
}
