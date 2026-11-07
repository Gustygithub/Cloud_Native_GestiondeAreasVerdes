package com.areasverdes.metricas.config;

/**
 * Nombres de los tópicos de Kafka del contrato compartido (idénticos en todos los microservicios).
 * La key de todos los mensajes es el areaVerdeId (String): Kafka garantiza orden por partición,
 * así que los eventos de una misma área se procesan en el orden en que se publicaron.
 */
public final class KafkaTopicos {

    /** Eventos de reportes ciudadanos (ms-reportes y simulador). 6 particiones, retención 7 días. */
    public static final String REPORTES_EVENTOS = "areasverdes.reportes.eventos";

    /** Eventos de mantenimientos (ms-areas y simulador). 3 particiones, retención 30 días (auditoría). */
    public static final String MANTENIMIENTOS_EVENTOS = "areasverdes.mantenimientos.eventos";

    /** Último snapshot de métricas por área (tópico compactado, lo produce ms-metricas). */
    public static final String METRICAS_AREA = "areasverdes.metricas.area";

    /** Sufijo de los Dead Letter Topics (mensajes que no se pudieron procesar). */
    public static final String SUFIJO_DLT = ".DLT";

    public static final String REPORTES_EVENTOS_DLT = REPORTES_EVENTOS + SUFIJO_DLT;
    public static final String MANTENIMIENTOS_EVENTOS_DLT = MANTENIMIENTOS_EVENTOS + SUFIJO_DLT;

    /** Consumer group de ms-metricas: varias instancias del mismo grupo se reparten las particiones. */
    public static final String GRUPO_METRICAS = "metricas-tiempo-real";

    /** Consumer group que lee los DLT de ms-metricas. */
    public static final String GRUPO_DLT = "metricas-dlt";

    public static final int PARTICIONES_REPORTES = 6;
    public static final int PARTICIONES_MANTENIMIENTOS = 3;
    public static final int PARTICIONES_METRICAS = 3;

    private KafkaTopicos() {
    }
}
