package com.areasverdes.reportes.messaging.kafka;

import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento publicado en el tópico {@value KafkaTopics#REPORTES_EVENTOS} (contrato JSON compartido;
 * cada consumidor tiene su propia copia del record). Key del mensaje = areaVerdeId.
 *
 * @param tipo           REPORTE_CREADO o REPORTE_ESTADO_CAMBIADO
 * @param origen         "ms-reportes" (o "simulador" en ms-metricas)
 * @param categoria      BASURA, PODA, ILUMINACION, JUEGOS_DANADOS u OTRO
 * @param estadoAnterior null en REPORTE_CREADO
 */
public record ReporteKafkaEvent(
        @NotBlank String eventId,
        @NotNull String tipo,
        @NotNull Instant occurredAt,
        int schemaVersion,
        String origen,
        @NotNull Long reporteId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        String categoria,
        String estadoAnterior,
        @NotBlank String estadoNuevo) {

    public static final String TIPO_CREADO = "REPORTE_CREADO";
    public static final String TIPO_ESTADO_CAMBIADO = "REPORTE_ESTADO_CAMBIADO";
    public static final int SCHEMA_VERSION = 1;

    /** Evento REPORTE_CREADO con la foto actual del reporte. */
    public static ReporteKafkaEvent creado(Reporte r) {
        return de(r, TIPO_CREADO, null);
    }

    /** Evento REPORTE_ESTADO_CAMBIADO: estadoAnterior → estado actual del reporte. */
    public static ReporteKafkaEvent estadoCambiado(Reporte r, EstadoReporte estadoAnterior) {
        return de(r, TIPO_ESTADO_CAMBIADO, estadoAnterior);
    }

    private static ReporteKafkaEvent de(Reporte r, String tipo, EstadoReporte estadoAnterior) {
        return new ReporteKafkaEvent(
                UUID.randomUUID().toString(),
                tipo,
                Instant.now(),
                SCHEMA_VERSION,
                KafkaTopics.ORIGEN,
                r.getId(),
                r.getAreaVerdeId(),
                r.getAreaVerdeNombre(),
                r.getCategoria() != null ? r.getCategoria().name() : null,
                estadoAnterior != null ? estadoAnterior.name() : null,
                r.getEstado() != null ? r.getEstado().name() : null);
    }
}
