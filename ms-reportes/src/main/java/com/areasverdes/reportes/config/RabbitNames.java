package com.areasverdes.reportes.config;

/**
 * Nombres de la topología RabbitMQ. El exchange y las routing keys son el contrato con
 * ms-areas (deben coincidir con {@code com.areasverdes.areas.config.RabbitNames}); las
 * colas, bindings y el dead letter son propios de este servicio consumidor.
 */
public final class RabbitNames {

    /**
     * Container factory con acknowledge-mode MANUAL: la usan los listeners de trabajo, que
     * confirman (basicAck) o rechazan (basicNack) cada mensaje ellos mismos. El listener RPC
     * no la usa: sigue en AUTO porque su respuesta se publica al volver el método.
     */
    public static final String MANUAL_ACK_CONTAINER_FACTORY = "rabbitManualAckContainerFactory";

    public static final String MANTENIMIENTO_EXCHANGE = "areas.mantenimiento.exchange";

    public static final String RK_MANTENIMIENTO_PROGRAMADO = "mantenimiento.programado";
    public static final String RK_MANTENIMIENTO_COMPLETADO = "mantenimiento.completado";

    /** Recibe programado + completado: actualiza el estado de los reportes. */
    public static final String REPORTES_MANTENIMIENTO_QUEUE = "reportes.mantenimiento.queue";
    /** Recibe solo completado: notifica a los ciudadanos (simulado). */
    public static final String NOTIFICACIONES_COMPLETADO_QUEUE = "notificaciones.completado.queue";

    // ---------- Dead letter: UNA DLQ por cola de trabajo ----------

    /**
     * Dead letter exchange (direct) compartido por todas las colas de trabajo. Cada cola hace dead-letter
     * con SU propia routing key, que es el nombre de su DLQ ("<cola>.dlq"), así que cada DLQ solo recibe
     * lo que murió en su cola de origen.
     */
    public static final String MANTENIMIENTO_DLX = "areas.mantenimiento.dlx";
    public static final String DLQ_SUFIJO = ".dlq";

    public static final String REPORTES_MANTENIMIENTO_DLQ = REPORTES_MANTENIMIENTO_QUEUE + DLQ_SUFIJO;
    public static final String NOTIFICACIONES_COMPLETADO_DLQ = NOTIFICACIONES_COMPLETADO_QUEUE + DLQ_SUFIJO;

    /** Nombre de la DLQ de una cola de trabajo, y también la routing key con la que esa cola hace dead-letter. */
    public static String dlqDe(String cola) {
        return cola + DLQ_SUFIJO;
    }

    // ---------- Publish/Subscribe de reportes (TOPIC exchange) ----------

    /** Topic exchange donde ms-reportes publica los eventos de reportes. */
    public static final String REPORTES_EVENTS_EXCHANGE = "reportes.events";
    /** Prefijos de routing key: se completan con la categoría en minúscula (reporte.creado.poda). */
    public static final String RK_REPORTE_CREADO_PREFIJO = "reporte.creado.";
    public static final String RK_REPORTE_RESUELTO_PREFIJO = "reporte.resuelto.";

    /** Suscriptor: cuadrilla de poda. Solo reportes NUEVOS de categoría PODA. */
    public static final String CUADRILLA_PODA_QUEUE = "cuadrilla.poda.queue";
    public static final String CUADRILLA_PODA_DLQ = CUADRILLA_PODA_QUEUE + DLQ_SUFIJO;
    public static final String BK_CUADRILLA_PODA = "reporte.creado.poda";
    /** Suscriptor: auditoría. TODOS los eventos de reportes (# = cero o más palabras). */
    public static final String AUDITORIA_REPORTES_QUEUE = "auditoria.reportes.queue";
    public static final String AUDITORIA_REPORTES_DLQ = AUDITORIA_REPORTES_QUEUE + DLQ_SUFIJO;
    public static final String BK_AUDITORIA = "reporte.#";
    /** Cola de ms-areas (la declara ms-areas, con su DLQ): acá solo se usa para administrar su DLQ. */
    public static final String AREAS_REPORTES_QUEUE = "areas.reportes.queue";
    public static final String AREAS_REPORTES_DLQ = AREAS_REPORTES_QUEUE + DLQ_SUFIJO;

    // ---------- Request/Reply (RPC): consulta síncrona de áreas (ms-reportes es el CLIENTE) ----------

    /** Exchange y routing key del servidor RPC de ms-areas (deben coincidir con sus RabbitNames). */
    public static final String AREAS_RPC_EXCHANGE = "areas.rpc.exchange";
    public static final String RK_AREA_CONSULTAR = "area.consultar";
    /** Cola del servidor RPC (la declara ms-areas); acá solo se usa para monitorearla. */
    public static final String AREAS_CONSULTA_QUEUE = "areas.consulta.queue";

    private RabbitNames() {
    }
}
