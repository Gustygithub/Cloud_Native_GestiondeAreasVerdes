package com.areasverdes.areas.config;

/**
 * Nombres de la topología RabbitMQ compartida con ms-reportes. Son el contrato entre
 * servicios: deben coincidir con los de {@code com.areasverdes.reportes.config.RabbitNames}.
 * ms-areas es solo productor, así que únicamente usa el exchange y las routing keys.
 */
public final class RabbitNames {

    public static final String MANTENIMIENTO_EXCHANGE = "areas.mantenimiento.exchange";

    public static final String RK_MANTENIMIENTO_PROGRAMADO = "mantenimiento.programado";
    public static final String RK_MANTENIMIENTO_COMPLETADO = "mantenimiento.completado";

    private RabbitNames() {
    }
}
