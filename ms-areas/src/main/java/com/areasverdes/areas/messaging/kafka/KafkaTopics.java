package com.areasverdes.areas.messaging.kafka;

/**
 * Nombres de tópicos y consumer groups de Kafka (contrato compartido entre microservicios).
 * Kafka complementa a RabbitMQ: los nombres de exchanges/colas siguen en RabbitNames.
 */
public final class KafkaTopics {

    /** Stream de eventos de reportes (6 particiones, key = areaVerdeId → orden por área). */
    public static final String REPORTES_EVENTOS = "areasverdes.reportes.eventos";
    /** Stream de eventos de mantenimiento (3 particiones, retención 30 días para auditoría). */
    public static final String MANTENIMIENTOS_EVENTOS = "areasverdes.mantenimientos.eventos";
    /** Tópico compactado con el último snapshot de métricas por área (lo produce ms-metricas). */
    public static final String METRICAS_AREA = "areasverdes.metricas.area";

    /** Sufijo de los Dead Letter Topics (misma cantidad de particiones que su tópico origen). */
    public static final String SUFIJO_DLT = ".DLT";
    public static final String REPORTES_EVENTOS_DLT = REPORTES_EVENTOS + SUFIJO_DLT;
    public static final String MANTENIMIENTOS_EVENTOS_DLT = MANTENIMIENTOS_EVENTOS + SUFIJO_DLT;

    public static final int PARTICIONES_REPORTES = 6;
    public static final int PARTICIONES_MANTENIMIENTOS = 3;
    public static final int PARTICIONES_METRICAS = 3;

    /** Consumer group de ms-areas sobre el stream de reportes (analítica histórica por área). */
    public static final String GRUPO_REPORTES_SYNC = "areas-reportes-sync";
    /** Consumer group de ms-areas sobre el DLT de reportes (solo registra los fallidos). */
    public static final String GRUPO_DLT = "areas-dlt";

    /** Valor del campo "origen" de los eventos que publica este servicio. */
    public static final String ORIGEN = "ms-areas";

    private KafkaTopics() {
    }
}
