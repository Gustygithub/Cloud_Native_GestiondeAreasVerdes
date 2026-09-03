package com.areasverdes.areas.service;

/** Regla de negocio: no se puede programar un mantenimiento sobre un área ya en mantenimiento. */
public class AreaEnMantenimientoException extends RuntimeException {
    public AreaEnMantenimientoException(String areaVerdeNombre) {
        super("El área \"" + areaVerdeNombre + "\" ya está en mantenimiento");
    }
}
