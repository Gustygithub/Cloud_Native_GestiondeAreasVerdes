package com.areasverdes.areas.config;

/**
 * Nombres de la topología RabbitMQ compartida con ms-reportes. Son el contrato entre
 * servicios: deben coincidir con los de {@code com.areasverdes.reportes.config.RabbitNames}.
 * ms-areas es solo productor, así que únicamente usa el exchange y las routing keys.
 */
public final class RabbitNames {

    /**
     * Container factory con acknowledge-mode MANUAL: la usa el listener de trabajo (reportes), que confirma
     * (basicAck) o rechaza (basicNack) cada mensaje él mismo. El servidor RPC NO la usa: sigue en la factory
     * por defecto (AUTO) porque su respuesta se publica al volver el método.
     */
    public static final String MANUAL_ACK_CONTAINER_FACTORY = "rabbitManualAckContainerFactory";

    public static final String MANTENIMIENTO_EXCHANGE = "areas.mantenimiento.exchange";

    public static final String RK_MANTENIMIENTO_PROGRAMADO = "mantenimiento.programado";
    public static final String RK_MANTENIMIENTO_COMPLETADO = "mantenimiento.completado";

    // ---------- Publish/Subscribe de reportes (ms-areas es SUSCRIPTOR) ----------

    /** Topic exchange de ms-reportes (debe coincidir con com.areasverdes.reportes.config.RabbitNames). */
    public static final String REPORTES_EVENTS_EXCHANGE = "reportes.events";
    /** Cola propia de ms-areas: cuenta los reportes nuevos por área. */
    public static final String AREAS_REPORTES_QUEUE = "areas.reportes.queue";
    /** * = exactamente una palabra: reporte.creado.poda, reporte.creado.basura... → agrega el pendiente. */
    public static final String BK_AREAS_REPORTES_CREADOS = "reporte.creado.*";
    /** reporte.resuelto.poda, reporte.resuelto.basura... → quita el pendiente. */
    public static final String BK_AREAS_REPORTES_RESUELTOS = "reporte.resuelto.*";
    /** Prefijos de routing key con los que el listener distingue el tipo de evento. */
    public static final String RK_CREADO_PREFIJO = "reporte.creado.";
    public static final String RK_RESUELTO_PREFIJO = "reporte.resuelto.";

    /** Dead letter compartido con ms-reportes: los rechazados terminan en la DLQ del panel. */
    public static final String MANTENIMIENTO_DLX = "areas.mantenimiento.dlx";
    public static final String RK_DEAD_LETTER = "mantenimiento.dead";

    // ---------- Request/Reply (RPC): consulta síncrona de áreas (ms-areas es el SERVIDOR) ----------

    public static final String AREAS_RPC_EXCHANGE = "areas.rpc.exchange";
    /** Sin DLX a propósito: en RPC los errores se RESPONDEN al cliente, no se encolan. */
    public static final String AREAS_CONSULTA_QUEUE = "areas.consulta.queue";
    public static final String RK_AREA_CONSULTAR = "area.consultar";

    private RabbitNames() {
    }
}
