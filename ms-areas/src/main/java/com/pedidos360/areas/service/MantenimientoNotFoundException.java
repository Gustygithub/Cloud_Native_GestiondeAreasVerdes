package com.pedidos360.areas.service;

public class MantenimientoNotFoundException extends RuntimeException {
    public MantenimientoNotFoundException(Long id) {
        super("Mantenimiento no encontrado: " + id);
    }
}
