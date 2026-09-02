package com.pedidos360.reportes.service;

public class ReporteNotFoundException extends RuntimeException {
    public ReporteNotFoundException(Long id) {
        super("Reporte no encontrado: " + id);
    }
}
