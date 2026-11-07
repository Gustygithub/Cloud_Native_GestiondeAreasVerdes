package com.areasverdes.reportes.messaging.kafka;

/**
 * Nombres de tópicos y consumer groups de Kafka (contrato compartido entre microservicios).
 * Kafka COMPLEMENTA a RabbitMQ: RabbitMQ sigue con los flujos de trabajo (DLQ, outbox, pub/sub,
 * RPC); Kafka transporta el stream de eventos para métricas en tiempo real y auditoría.
 */
public final class KafkaTopics {

    /** Eventos de reportes (key = areaVerdeId → orden por área). Productor: ms-reportes. */
    public static final String REPORTES_EVENTOS = "areasverdes.reportes.eventos";
    /** Eventos de mantenimiento (key = areaVerdeId). Productor: ms-areas. Aquí se consume para auditoría. */
    public static final String MANTENIMIENTOS_EVENTOS = "areasverdes.mantenimientos.eventos";

    /** Sufijo de los dead letter topics (DeadLetterPublishingRecoverer conserva la partición). */
    public static final String SUFIJO_DLT = ".DLT";
    public static final String REPORTES_EVENTOS_DLT = REPORTES_EVENTOS + SUFIJO_DLT;
    public static final String MANTENIMIENTOS_EVENTOS_DLT = MANTENIMIENTOS_EVENTOS + SUFIJO_DLT;

    /** Particiones del contrato (los DLT tienen las mismas que su tópico origen). */
    public static final int PARTICIONES_REPORTES = 6;
    public static final int PARTICIONES_MANTENIMIENTOS = 3;

    /** Retenciones del contrato (ms). */
    public static final String RETENCION_REPORTES_MS = "604800000";        // 7 días
    public static final String RETENCION_MANTENIMIENTOS_MS = "2592000000"; // 30 días (auditoría)
    public static final String RETENCION_DLT_MS = "1209600000";            // 14 días

    /** Consumer group de ms-reportes sobre mantenimientos.eventos. */
    public static final String GRUPO_AUDITORIA = "reportes-auditoria";
    /** Consumer group de ms-reportes sobre el DLT de mantenimientos. */
    public static final String GRUPO_DLT = "reportes-dlt";

    /** Valores del campo "origen" que publica este servicio. */
    public static final String ORIGEN = "ms-reportes";

    private KafkaTopics() {
    }
}
