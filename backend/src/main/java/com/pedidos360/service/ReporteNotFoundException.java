package com.pedidos360.service;

public class ReporteNotFoundException extends RuntimeException {
    public ReporteNotFoundException(Long id) {
        super("Reporte no encontrado: " + id);
    }
}
