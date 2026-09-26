package com.areasverdes.reportes.config;

/**
 * Nombres de la topología RabbitMQ. El exchange y las routing keys son el contrato con
 * ms-areas (deben coincidir con {@code com.areasverdes.areas.config.RabbitNames}); las
 * colas, bindings y el dead letter son propios de este servicio consumidor.
 */
public final class RabbitNames {

    public static final String MANTENIMIENTO_EXCHANGE = "areas.mantenimiento.exchange";

    public static final String RK_MANTENIMIENTO_PROGRAMADO = "mantenimiento.programado";
    public static final String RK_MANTENIMIENTO_COMPLETADO = "mantenimiento.completado";

    /** Recibe programado + completado: actualiza el estado de los reportes. */
    public static final String REPORTES_MANTENIMIENTO_QUEUE = "reportes.mantenimiento.queue";
    /** Recibe solo completado: notifica a los ciudadanos (simulado). */
    public static final String NOTIFICACIONES_COMPLETADO_QUEUE = "notificaciones.completado.queue";

    public static final String MANTENIMIENTO_DLX = "areas.mantenimiento.dlx";
    public static final String MANTENIMIENTO_DLQ = "areas.mantenimiento.dlq";
    /** Routing key con la que los mensajes rechazados llegan al DLX. */
    public static final String RK_DEAD_LETTER = "mantenimiento.dead";

    private RabbitNames() {
    }
}
